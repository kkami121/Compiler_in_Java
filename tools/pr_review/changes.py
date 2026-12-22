"""Read immutable blobs. Never check out, build, or run the PR head."""
import base64
import json
import os
import re
import subprocess
from dataclasses import dataclass, field
from pathlib import PurePosixPath

FILE_LIMIT = 1 << 20
BODY_LIMIT = 4 << 20
MAX_FILES = 50
HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@", re.M)
SUPPRESSION = re.compile(r"#\s*(?:noqa|nosec)\b|//\s*NOSONAR\b|codeanalyzer:\s*ignore", re.I)


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode()


def git(*args, env=None):
    return subprocess.run(["git", *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          env=env, timeout=90, check=True).stdout


def fetch_head(pr, token):
    # checkout@v6 fetch-depth: 0 provides the base history. A fork head may be absent.
    try:
        git("cat-file", "-e", pr["head"]["sha"] + "^{commit}")
    except subprocess.CalledProcessError:
        auth = base64.b64encode(("x-access-token:" + token).encode()).decode()
        server = os.environ["GITHUB_SERVER_URL"]
        env = dict(os.environ, GIT_CONFIG_COUNT="1", GIT_CONFIG_KEY_0="http.extraheader",
                   GIT_CONFIG_VALUE_0="Authorization: Basic " + auth, GIT_TERMINAL_PROMPT="0")
        git("fetch", "--no-tags", "--no-recurse-submodules",
            f"{server}/{os.environ['GITHUB_REPOSITORY']}.git", f"refs/pull/{pr['number']}/head", env=env)
        if git("rev-parse", "FETCH_HEAD").decode().strip() != pr["head"]["sha"]:
            raise RuntimeError("PR head changed")


@dataclass
class Changes:
    files: list = field(default_factory=list)
    ranges: dict = field(default_factory=dict)
    skipped: list = field(default_factory=list)
    suppressed: int = 0
    config: dict = field(default_factory=dict)

    def anchor(self, path, start, end):
        for lo, hi in self.ranges.get(path, ()):
            if lo <= end and start <= hi:
                return max(start, lo)
        return None


def unsafe(path):
    return (not path or len(path.encode()) > 500 or path.startswith("/")
            or any(p in ("", ".", "..") for p in path.split("/"))
            or re.search(r'[:\\\x00-\x1f\x7f]', path))


def make_patch(old, new, path, content):
    if old.strip("0"):
        if int(git("cat-file", "-s", old)) > FILE_LIMIT:
            return None
        raw = git("diff", "--no-ext-diff", "--no-textconv", "--no-color", "--text",
                  "--unified=0", "--inter-hunk-context=0", old, new).decode("utf-8", "replace")
        first = HUNK.search(raw)
        if not first:
            return ""
        # Git can append an unchanged source line to the @@ header even with -U0.
        body = re.sub(r"^(@@ -\d+(?:,\d+)? \+\d+(?:,\d+)? @@)[^\n]*", r"\1",
                      raw[first.start():], flags=re.M)
    else:
        if not content:
            return ""
        lines = content.removesuffix("\n").split("\n")
        body = f"@@ -0,0 +1,{len(lines)} @@\n+" + "\n+".join(lines) + "\n"
    return f"--- a/{path}\n+++ b/{path}\n" + body


def collect(base, head):
    result = Changes()
    if git("ls-tree", base, "--", ".codeanalyzer.json").startswith(b"100"):
        result.config = json.loads(git("show", base + ":.codeanalyzer.json"))
        if not isinstance(result.config, dict):
            raise ValueError("Invalid base config")
    start = git("merge-base", base, head).decode().strip()
    raw = git("diff", "--raw", "-z", "--no-abbrev", "--no-ext-diff", "--no-textconv",
              "--find-renames", start, head)
    parts = iter(raw.rstrip(b"\0").split(b"\0") if raw else [])
    budget = BODY_LIMIT - len(encode(result.config)) - 4096
    for record in parts:
        old_mode, mode, old, new, status = record.decode().split()
        name = next(parts)
        if status[0] in "RC":
            name = next(parts)
        try:
            path = name.decode()
        except UnicodeDecodeError:
            result.skipped.append(["(non-UTF-8)", "파일명 인코딩"])
            continue
        if unsafe(path):
            result.skipped.append(["(invalid path)", "경로 형식"])
            continue
        if status == "D":
            result.skipped.append([path, "삭제"])
            continue
        if not mode.startswith("100") or old_mode not in (":000000", ":100644", ":100755"):
            result.skipped.append([path, "일반 파일 아님"])
            continue
        if PurePosixPath(path).suffix.lower() not in (".java", ".py", ".pyw"):
            result.skipped.append([path, "규칙 미지원"])
            continue
        if len(result.files) >= MAX_FILES or budget <= 0:
            result.skipped.append([path, "요청 한도"])
            continue
        if int(git("cat-file", "-s", new)) > FILE_LIMIT:
            result.skipped.append([path, "크기 제한"])
            continue
        try:
            content = git("cat-file", "blob", new).decode()
            if "\0" in content:
                raise ValueError()
        except ValueError:
            result.skipped.append([path, "UTF-8 텍스트 아님"])
            continue
        patch = make_patch(old, new, path, content)
        if patch is None:
            result.skipped.append([path, "이전 파일 크기 제한"])
            continue
        spans = [(int(m[1]), int(m[1]) + int(m[2] or 1) - 1)
                 for m in HUNK.finditer(patch) if m[2] != "0"]
        if not spans:
            result.skipped.append([path, "추가 줄 없음"])
            continue
        item = {"path": path, "content": content, "patch": patch}
        size = len(encode(item)) + 1
        if size > budget:
            result.skipped.append([path, "요청 한도"])
            continue
        budget -= size
        result.files.append(item)
        result.ranges[path] = spans
        result.suppressed += sum(1 for line in patch.split("\n")
                                 if line.startswith("+") and not line.startswith("+++ b/")
                                 and SUPPRESSION.search(line))
    return result
