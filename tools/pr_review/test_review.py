"""Run with python -m unittest discover -s tools/pr_review -v."""
import base64
import gzip
import json
import os
import subprocess
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest.mock import patch

from analyze import analyze
from changes import Changes, collect, encode
from main import main, restricted
from publish import BOT, SUMMARY, GitHub, comment, summary

IMAGE = os.environ.get("CODE_ANALYZER_TEST_IMAGE")
BASE = "password = 'old-example-value'\n"
ADDED = ('cursor.execute("SELECT * FROM users WHERE id = " + user_id)\n'
         'api_key = "demo-4d2K9x"\n')
PATH = "src/한 글 #1.py"


def pr_for(base, head):
    return {"state": "open", "number": 42, "user": {"login": "dev"},
            "base": {"sha": base, "repo": {"id": 1, "full_name": "sample/demo"}},
            "head": {"sha": head, "repo": {"id": 1}}}


class FakeGitHub(GitHub):
    def __init__(self, pr):
        self.pr = pr
        self.lines = []
        self.message = None
        self.creates = self.updates = 0
        self.reject = False

    def call(self, path, method="GET", data=None):
        if path == "/pulls/42":
            return self.pr
        if method == "GET" and path.startswith("/pulls/42/comments?"):
            return self.lines
        if method == "GET" and path.startswith("/issues/42/comments?"):
            return [self.message] if self.message else []
        if path == "/pulls/42/reviews" and method == "POST":
            assert data["event"] == "COMMENT" and data["commit_id"] == self.pr["head"]["sha"]
            if self.reject:
                raise urllib.error.HTTPError("", 422, "", None, None)
            self.lines.extend(dict(c, user={"login": BOT}) for c in data["comments"])
        elif path == "/issues/42/comments" and method == "POST":
            self.creates += 1
            self.message = dict(data, id=99, user={"login": BOT})
        elif path == "/issues/comments/99" and method == "PATCH":
            self.updates += 1
            self.message.update(data)
        elif path == "/code-scanning/sarifs" and method == "POST":
            assert data["commit_sha"] == self.pr["head"]["sha"]
            assert data["ref"] == "refs/pull/42/head"
            self.sarif = json.loads(gzip.decompress(base64.b64decode(data["sarif"])))
            return {"id": "sample"}
        elif path == "/code-scanning/sarifs/sample":
            return {"processing_status": "complete"}
        else:
            raise AssertionError((method, path))


class GitFixture(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(tmp.name)
        self.git("init", "-q")
        self.git("config", "core.autocrlf", "false")
        Path("src").mkdir()
        Path(PATH).write_bytes(BASE.encode())
        Path(".codeanalyzer.json").write_text('{"failOn":"high"}')
        self.base = self.commit()
        Path(PATH).write_bytes((BASE + ADDED).encode())
        Path(".codeanalyzer.json").write_text('{"exclude":["**/*.py"]}')
        self.pr = pr_for(self.base, self.commit())

    def git(self, *args):
        return subprocess.check_output(["git", *args], stderr=subprocess.PIPE).decode().strip()

    def commit(self):
        self.git("add", ".")
        self.git("-c", "user.name=test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "test")
        return self.git("rev-parse", "HEAD")

    def changes(self):
        return collect(self.base, self.pr["head"]["sha"])

    def test_only_changed_lines_and_trusted_config(self):
        changes = self.changes()
        self.assertEqual(changes.config, {"failOn": "high"})
        self.assertEqual(changes.ranges, {PATH: [(2, 3)]})
        self.assertEqual(changes.anchor(PATH, 1, 3), 2)
        self.assertIsNone(changes.anchor(PATH, 1, 1))
        self.assertNotIn("old-example", changes.files[0]["patch"])
        self.assertIn("old-example", changes.files[0]["content"])
        self.assertEqual(changes.skipped[0][1], "규칙 미지원")

    def test_rename_deletion_large_binary_unsupported_and_suppression(self):
        Path(PATH).write_bytes(BASE.encode())
        Path(PATH).rename("renamed.py")
        Path("bad.py").write_bytes(b"\0")
        Path("new.py").write_bytes(b"eval(x) # nosec\n")
        Path("large.java").write_bytes(b"x" * 1048577)
        Path("test.tsx").write_text("export default 0")
        Path(".codeanalyzer.json").unlink()
        self.pr["head"]["sha"] = self.commit()
        changes = self.changes()
        self.assertEqual(list(changes.ranges), ["new.py"])
        self.assertEqual(changes.suppressed, 1)
        self.assertEqual({reason for _, reason in changes.skipped},
                         {"규칙 미지원", "추가 줄 없음", "삭제", "UTF-8 텍스트 아님", "크기 제한"})

    def test_restricted_and_unsupported(self):
        self.assertFalse(restricted(self.pr))
        self.pr["user"]["login"] = "dependabot[bot]"
        self.assertTrue(restricted(self.pr))
        report, sarif = analyze(self.pr, Changes(skipped=[["test.tsx", "규칙 미지원"]]), "local", "high")
        self.assertIsNone(sarif)
        self.assertIn("검사 대상 없음", summary(report))

    def test_fork_uses_no_api_or_github_writes(self):
        self.pr["head"]["repo"]["id"] = 9
        Path("event.json").write_bytes(encode({"pull_request": self.pr}))
        env = dict(GITHUB_EVENT_NAME="pull_request", GITHUB_EVENT_PATH="event.json",
                   GITHUB_REPOSITORY="sample/demo", GITHUB_STEP_SUMMARY="summary.md",
                   GITHUB_OUTPUT="outputs", REVIEW_PHASE="all", REVIEW_GITHUB_TOKEN="test",
                   REVIEW_MODE="api", RUNNER_TEMP=os.getcwd())
        sarif = {"runs": [{"tool": {"driver": {"rules": []}}, "results": []}]}
        with patch.dict(os.environ, env), patch("analyze.docker_review", return_value=(
                sarif, [{"path": PATH, "rulesApplied": True, "errors": 0}], [], None, False)), \
                patch("analyze.api_review") as api, patch("main.GitHub") as github:
            self.assertEqual(main(), 0)
            api.assert_not_called()
            github.assert_not_called()
        self.assertIn("publish=false", Path("outputs").read_text())

    @patch("analyze.time.sleep")
    @patch("analyze.request")
    def test_api_poll_and_filter_model_output(self, request, sleep):
        job = "a" * 36
        row = {"path": PATH, "line": 2, "endLine": 2, "ruleId": "llm-bug", "severity": "HIGH",
               "message": "@user <b> [link](http://example.org)", "confidence": .88, "source": "llm",
               "fingerprint": "a" * 64, "remediation": "check"}
        request.side_effect = [{"id": job, "status": "queued"},
                               {"status": "completed", "files": [{"path": PATH, "rulesApplied": True, "errors": 0}],
                                "summary": {"passed": True}, "llm": {"status": "completed"},
                                "findings": [row, dict(row, line=1, endLine=1)]},
                               {"runs": [{"tool": {"driver": {"rules": []}}, "results": []}]}]
        report, _ = analyze(self.pr, self.changes(), "api", "high", url="https://review.example", key="test")
        self.assertEqual(len(report["issues"]), 1)
        self.assertFalse(report["failed"])
        self.assertNotIn("@user", comment(row)["body"])
        self.assertIn("AI 리뷰 · 신뢰도 0.88", comment(row)["body"])
        self.assertEqual(request.call_args_list[0].args[3]["options"]["scope"], "changed")
        self.assertEqual(request.call_args_list[0].args[3]["options"]["llm"], "local")
        self.assertTrue(request.call_args.args[0].endswith(job + "/sarif"))

    def test_stale_head_and_failed_location(self):
        hub = FakeGitHub(self.pr)
        report, _ = analyze(self.pr, Changes(), "local", "high")
        report["issues"] = [{"source": "rule", "ruleId": "check", "fingerprint": "f"*64,
                             "line": 2, "severity": "LOW", "path": PATH, "message": "test"}]
        hub.reject = True
        hub.comments(report, 10)
        self.assertIn("L2", hub.message["body"])
        self.pr["head"]["sha"] = "d" * 40
        hub.reject = False
        hub.comments(report, 10)
        self.assertEqual((hub.updates, len(hub.lines)), (0, 0))

    @unittest.skipUnless(IMAGE, "set CODE_ANALYZER_TEST_IMAGE to a built CLI image")
    def test_docker_pr_and_repush(self):
        hub = FakeGitHub(self.pr)
        for expected in (2, 3):
            report, sarif = analyze(self.pr, self.changes(), "local", "high", image=IMAGE)
            self.assertTrue(report["failed"])
            self.assertEqual({(r["ruleId"], r["line"]) for r in report["issues"]},
                             {("sql-injection", expected), ("hardcoded-secret", expected + 1)})
            hub.comments(report, 20)
            hub.upload(report, sarif)
            self.assertEqual(len(hub.lines), 2)
            self.assertEqual(len(hub.sarif["runs"][0]["results"]), 2)
            self.assertNotIn("demo-4d2K9x", json.dumps([hub.lines, hub.sarif, report]))
            self.assertTrue(all(line["side"] == "RIGHT" for line in hub.lines))
            self.assertIn("규칙 sql-injection · CWE-89", " ".join(c["body"] for c in hub.lines))
            if expected == 2:
                Path(PATH).write_bytes(("\n" + BASE + ADDED).encode())
                self.pr["head"]["sha"] = self.commit()
        self.assertEqual((hub.creates, hub.updates), (1, 1))
        self.assertIn(SUMMARY, hub.message["body"])
        self.assertIn(self.pr["head"]["sha"][:12], hub.message["body"])
