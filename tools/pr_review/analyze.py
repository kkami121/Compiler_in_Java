"""Adapters for the trusted Docker CLI and the review service."""
import json
import re
import subprocess
import tempfile
import time
import urllib.parse
import urllib.request
from pathlib import Path

from changes import encode

LEVELS = ("INFO", "LOW", "MEDIUM", "HIGH", "CRITICAL")
ROOT = Path(__file__).resolve().parents[2]


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def request(url, headers, method="GET", data=None):
    req = urllib.request.Request(url, None if data is None else encode(data),
                                 {**headers, "Content-Type": "application/json"}, method=method)
    with urllib.request.build_opener(NoRedirect).open(req, timeout=40) as response:
        return json.load(response)


def docker_review(changes, threshold, image):
    if not image:
        # Only the action's trusted source tree is used as build context.
        build = subprocess.run(["docker", "build", "--quiet", str(ROOT)], check=True,
                               stdout=subprocess.PIPE, timeout=900)
        image = build.stdout.decode().strip().splitlines()[-1]
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        root.chmod(0o755)
        for item in changes.files:
            path = root / "src" / item["path"]
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(item["content"].encode())
        (root / "config.json").write_bytes(encode(changes.config))
        (root / "changes.patch").write_bytes("".join(f["patch"] for f in changes.files).encode())
        # The CLI's unprivileged user needs read/traverse access even with a strict runner umask.
        for entry in root.rglob("*"):
            entry.chmod(0o755 if entry.is_dir() else 0o644)
        cmd = ["docker", "run", "--rm", "--network=none", "--read-only", "--cap-drop=ALL",
               "--security-opt=no-new-privileges", "--cpus=2", "--memory=768m", "--pids-limit=128",
               "--mount", f"type=bind,source={root},target=/input,readonly", "-w", "/input/src",
               image, "analyze", *("./" + f["path"] for f in changes.files),
               "--config", "/input/config.json", "--diff", "/input/changes.patch",
               "--format", "sarif", "--fail-on", threshold]
        proc = subprocess.run(cmd, capture_output=True, timeout=120)
        if proc.returncode not in (0, 1) or not proc.stdout:
            raise RuntimeError("Docker CLI failed")
        sarif = json.loads(proc.stdout)
    run = sarif["runs"][0]
    files = [{"path": urllib.parse.unquote(f["uri"]), **f} for f in run["properties"]["analyzedFiles"]]
    return sarif, files, [], None, proc.returncode == 1


def api_review(changes, threshold, pr, url, key):
    parts = urllib.parse.urlsplit(url)
    local = parts.scheme == "http" and parts.hostname in ("localhost", "127.0.0.1", "::1")
    if (not key or not parts.hostname or parts.username or parts.password or parts.query or parts.fragment
            or not (parts.scheme == "https" or local)):
        raise ValueError("Invalid API settings")
    endpoint = url.rstrip("/") + "/v1/reviews"
    headers = {"X-API-Key": key}
    payload = {"repository": pr["base"]["repo"]["full_name"], "base": pr["base"]["sha"],
               "head": pr["head"]["sha"], "files": changes.files,
               "options": {"scope": "changed", "llm": "local", "failOn": threshold,
                           "config": changes.config}}
    job = request(endpoint, headers, "POST", payload)
    if not re.fullmatch(r"[0-9a-f-]{36}", job["id"]):
        raise ValueError("Invalid review id")
    endpoint += "/" + job["id"]
    deadline = time.monotonic() + 240
    while job["status"] in ("queued", "running"):
        if time.monotonic() >= deadline:
            raise TimeoutError()
        time.sleep(3)
        job = request(endpoint, headers)
    if job["status"] != "completed":
        raise RuntimeError("Review failed")
    sarif = request(endpoint + "/sarif", headers)
    ai = [row for row in job["findings"] if row["source"] == "llm"]
    return sarif, job["files"], ai, job.get("llm"), not job["summary"]["passed"]


def read_rules(sarif):
    run = sarif["runs"][0]
    catalog = {rule["id"]: rule for rule in run["tool"]["driver"]["rules"]}
    for result in run["results"]:
        rule = catalog[result["ruleId"]]
        loc = result["locations"][0]["physicalLocation"]
        region = loc["region"]
        # Prefer fixed catalog text. Legacy messages can include source identifiers.
        result["message"] = rule["fullDescription"]
        tags = rule["properties"]["tags"]
        yield {"path": urllib.parse.unquote(loc["artifactLocation"]["uri"]),
               "line": region["startLine"], "endLine": region["endLine"],
               "fingerprint": result["partialFingerprints"]["primaryLocationLineHash"],
               "source": "rule", "severity": result["properties"]["severity"],
               "ruleId": rule["id"], "cwe": next((x for x in tags if x.startswith("CWE-")), None),
               "message": result["message"]["text"],
               "remediation": rule["help"]["text"].split("\n", 1)[0]}


def analyze(pr, changes, mode, threshold, image="", url="", key=""):
    report = {"head": pr["head"]["sha"], "base": pr["base"]["sha"], "number": pr["number"],
              "mode": mode, "threshold": threshold, "suppressed": changes.suppressed,
              "files": 0, "skipped": changes.skipped, "issues": [], "errors": [],
              "failed": False, "llm": None}
    if not changes.files:
        return report, None
    if mode == "api":
        sarif, files, ai, llm, failed = api_review(changes, threshold, pr, url, key)
        if llm:
            report["llm"] = {"status": llm["status"], "reason": llm.get("reason"),
                             "skippedHunks": llm.get("skippedHunks", 0)}
    else:
        sarif, files, ai, _, failed = docker_review(changes, threshold, image)
    applied = set()
    for item in files:
        if item["rulesApplied"]:
            applied.add(item["path"])
            if item["errors"]:
                report["errors"].append(item["path"])
    report["files"] = len(applied)
    for path in changes.ranges.keys() - applied:
        report["skipped"].append([path, "설정 제외 또는 미검사"])
    report["failed"] = failed and bool(applied)
    for row in [*read_rules(sarif), *ai]:
        path = row["path"]
        anchor = changes.anchor(path, row["line"], row["endLine"])
        if path not in applied or not anchor:
            continue
        if row["source"] == "llm" and anchor != row["line"]:
            continue
        if not re.fullmatch("[a-f0-9]{64}", row["fingerprint"]):
            raise ValueError("Invalid finding fingerprint")
        row["line"] = anchor
        report["issues"].append(row)
        if row["source"] == "rule" and LEVELS.index(row["severity"]) >= LEVELS.index(threshold.upper()):
            report["failed"] = True
    report["issues"].sort(key=lambda i: -LEVELS.index(i["severity"]))
    return report, sarif
