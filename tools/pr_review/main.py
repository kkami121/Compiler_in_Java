"""Entry point for the Code Analyzer composite action."""
import json
import os
import re
import sys
import urllib.error
from pathlib import Path

from analyze import analyze
from changes import collect, encode, fetch_head
from publish import GitHub, summary


def restricted(pr):
    head = pr["head"].get("repo") or {}
    return (not head.get("id") or head["id"] != pr["base"]["repo"]["id"]
            or pr["user"]["login"] == "dependabot[bot]")


def write_outputs(directory, report, readonly):
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        print(f"directory={directory}", file=out)
        print("failed=" + str(report["failed"]).lower(), file=out)
        print("publish=" + str(not readonly).lower(), file=out)
        print("scannable=" + str(bool(report["files"])).lower(), file=out)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as log:
        print(summary(report), file=log)


def main():
    if os.environ["GITHUB_EVENT_NAME"] != "pull_request":
        raise ValueError("Only pull_request is supported")
    pr = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_bytes())["pull_request"]
    repo = os.environ["GITHUB_REPOSITORY"]
    if (pr["base"]["repo"]["full_name"].lower() != repo.lower() or type(pr["number"]) is not int
            or not all(re.fullmatch("[0-9a-f]{40}", pr[s]["sha"]) for s in ("head", "base"))):
        raise ValueError("Invalid PR")
    readonly = restricted(pr)
    phase = os.environ["REVIEW_PHASE"]
    if phase not in ("all", "analyze", "comments", "sarif"):
        raise ValueError("Unknown phase")
    token = os.environ.pop("REVIEW_GITHUB_TOKEN")
    key = os.environ.pop("REVIEW_API_KEY", "")
    directory = Path(os.environ["RUNNER_TEMP"]) / "code-analyzer-results"
    result_path = directory / "report.json"
    sarif_path = directory / "review.sarif"
    if phase in ("all", "analyze"):
        mode = "local" if readonly else os.environ["REVIEW_MODE"]
        if mode not in ("local", "api"):
            raise ValueError("Unknown mode")
        fetch_head(pr, token)
        changes = collect(pr["base"]["sha"], pr["head"]["sha"])
        threshold = (os.environ.get("REVIEW_FAIL_ON") or changes.config.get("failOn", "high")).lower()
        if threshold not in ("low", "medium", "high", "critical"):
            raise ValueError("Unknown threshold")
        report, sarif = analyze(pr, changes, mode, threshold, url=os.environ.get("REVIEW_API_URL", ""),
                                key=key if mode == "api" else "")
        directory.mkdir(exist_ok=True)
        result_path.write_bytes(encode(report))
        if sarif:
            sarif_path.write_bytes(encode(sarif))
        else:
            sarif_path.unlink(missing_ok=True)
        write_outputs(directory, report, readonly)
    elif readonly:
        return 0
    else:
        report = json.loads(result_path.read_bytes())
        if (report["head"], report["base"], report["number"]) != (
                pr["head"]["sha"], pr["base"]["sha"], pr["number"]):
            raise ValueError("Mismatched review artifact")
    if not readonly:
        github = GitHub(os.environ["GITHUB_API_URL"], repo, token)
        if phase in ("comments", "all"):
            limit = int(os.environ["REVIEW_COMMENT_LIMIT"])
            if not 0 <= limit <= 50:
                raise ValueError("Invalid comment limit")
            github.comments(report, limit)
        if phase in ("sarif", "all") and report["files"]:
            github.upload(report, json.loads(sarif_path.read_bytes()))
    # In split mode the workflow gates after archiving the report.
    return int(phase == "all" and report["failed"])


if __name__ == "__main__":
    try:
        sys.exit(main())
    except urllib.error.HTTPError as error:
        print(f"::error::Review HTTP {error.code}. Check permissions and endpoint.")
        sys.exit(2)
    except Exception as error:
        # No request bodies, Git paths, model output, CLI stderr or credentials in logs.
        print(f"::error::Review failed ({type(error).__name__}). Check checkout, CLI and review settings.")
        sys.exit(2)
