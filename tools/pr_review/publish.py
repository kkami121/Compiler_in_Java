"""GitHub REST publishing. No local checkout or execution of PR files."""
import base64
import gzip
import re
import time
import urllib.error
from collections import Counter

from analyze import LEVELS, request
from changes import encode

SUMMARY = "<!-- code-analyzer:summary:v1 -->"
MARKER = re.compile(r"^<!-- code-analyzer:finding:([0-9a-f]{64}) -->")
BOT = "github-actions[bot]"


def literal(value, limit=600):
    # Keep PR paths and model-generated text out of links, mentions, HTML and markers.
    text = " ".join(str(value).split())[:limit]
    text = text.translate(str.maketrans("@" + chr(96) + "<>|", "＠ˋ‹›｜"))
    return chr(96) + text + chr(96)


def label(report):
    if report["failed"]:
        return "실패"
    if not report["files"]:
        return "검사 대상 없음"
    if report["errors"]:
        return "검사 미완료"
    return "검사한 규칙 기준 통과"


def summary(report, notes=()):
    rows = [SUMMARY, "## Code Analyzer · " + label(report), "",
            f"커밋 {literal(report['head'][:12])} · {report['mode']} · 기준 {report['threshold'].upper()}",
            f"검사 {report['files']}개 · 생략 {len(report['skipped'])}개 · "
            f"구문·어휘 오류 파일 {len(report['errors'])}개 · 추가된 억제 표시 후보 {report['suppressed']}줄",
            "", "| 출처 | " + " | ".join(reversed(LEVELS)) + " |", "|---|---:|---:|---:|---:|---:|"]
    for source, title in (("rule", "규칙"), ("llm", "AI 리뷰")):
        counts = Counter(i["severity"] for i in report["issues"] if i["source"] == source)
        rows.append("| " + title + " | " + " | ".join(str(counts[l]) for l in reversed(LEVELS)) + " |")
    rows.append("")
    if report["mode"] == "api" and report["files"]:
        ai = report["llm"] or {"status": "미실행"}
        rows.append("AI 상태 " + literal(ai["status"]) + " " + literal(ai.get("reason") or "—")
                    + f" · 생략 구간 {ai.get('skippedHunks', 0)}개 · AI 의견과 신뢰도는 사람이 확인하세요.")
    for title, details in (("구문·어휘 오류", [literal(p, 130) for p in report["errors"]]),
                           ("생략", [literal(p, 130) + " · " + why for p, why in report["skipped"][:30]]),
                           ("줄 댓글을 게시하지 못한 항목", notes)):
        if details:
            rows.extend(["", "### " + title, *("- " + d for d in details[:30])])
    if len(report["skipped"]) > 30 or len(notes) > 30:
        rows.append("전체 목록은 실행 결과 파일을 확인하세요.")
    return "\n".join(rows)


def comment(row):
    if row["source"] == "rule":
        tag = "규칙 " + row["ruleId"] + (" · " + row["cwe"] if row.get("cwe") else "")
    else:
        tag = f"AI 리뷰 · 신뢰도 {row['confidence']:.2g}"
    body = (f"<!-- code-analyzer:finding:{row['fingerprint']} -->\n"
            f"**[{tag}]** · {row['severity']}\n\n" + literal(row["message"]))
    if row.get("remediation"):
        body += "\n\n**수정 제안** " + literal(row["remediation"])
    return {"path": row["path"], "line": row["line"], "side": "RIGHT", "body": body}


class GitHub:
    def __init__(self, base, repo, token):
        self.endpoint = f"{base}/repos/{repo}"
        self.headers = {"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json"}

    def call(self, path, method="GET", data=None):
        return request(self.endpoint + path, self.headers, method, data)

    def pages(self, path):
        page = 1
        while True:
            rows = self.call(f"{path}?per_page=100&page={page}")
            yield from rows
            if len(rows) < 100:
                return
            page += 1

    def current(self, report):
        pr = self.call(f"/pulls/{report['number']}")
        return (pr["state"] == "open" and pr["head"]["sha"] == report["head"]
                and pr["base"]["sha"] == report["base"])

    def comments(self, report, limit):
        number = report["number"]
        pull = f"/pulls/{number}"
        issue = f"/issues/{number}/comments"
        seen = set()
        for row in self.pages(pull + "/comments"):
            match = MARKER.match(row["body"])
            if match and row["user"]["login"] == BOT:
                seen.add(match[1])
        existing = next((c["id"] for c in self.pages(issue)
                         if c["user"]["login"] == BOT and c["body"].startswith(SUMMARY)), None)
        pending = []
        for finding in report["issues"]:
            if finding["fingerprint"] not in seen:
                seen.add(finding["fingerprint"])
                pending.append(finding)
        if not self.current(report):
            return
        posted = min(limit, len(pending))
        failure = None
        if posted:
            try:
                self.call(pull + "/reviews", "POST", {
                    "commit_id": report["head"], "event": "COMMENT",
                    "comments": [comment(row) for row in pending[:posted]]})
            except urllib.error.HTTPError as err:
                err.close()
                # The diff may be truncated or a position may no longer be commentable.
                posted = 0
                if err.code != 422:
                    failure = err
        notes = [literal(row["path"], 120) + f" L{row['line']} · " + literal(row["ruleId"])
                 for row in pending[posted:]]
        if self.current(report):
            data = {"body": summary(report, notes)}
            if existing:
                self.call(f"/issues/comments/{existing}", "PATCH", data)
            else:
                self.call(issue, "POST", data)
        if failure:
            raise failure

    def upload(self, report, sarif):
        if not self.current(report):
            return
        result = self.call("/code-scanning/sarifs", "POST", {
            "commit_sha": report["head"], "ref": f"refs/pull/{report['number']}/head",
            "sarif": base64.b64encode(gzip.compress(encode(sarif))).decode()})
        for _ in range(30):
            state = self.call("/code-scanning/sarifs/" + result["id"])["processing_status"]
            if state == "complete":
                return
            if state == "failed":
                raise RuntimeError("Code scanning rejected SARIF")
            time.sleep(2)
        raise TimeoutError("Code scanning processing timeout")
