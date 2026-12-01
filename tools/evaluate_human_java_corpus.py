"""Measure review-queue false positives on an external human-written Java corpus."""

import argparse
import csv
import hashlib
import json
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

import numpy as np

from benchmark_public_origin import measured, read_features
from compare_origin_models import MODELS, SETS, threshold
from evaluate_origin import FEATURES


def read_java(path):
    raw = path.read_bytes()
    for encoding in ("utf-8-sig", "cp949"):
        try:
            return raw.decode(encoding), encoding, hashlib.sha256(raw).hexdigest()
        except UnicodeDecodeError:
            pass
    raise UnicodeError("cannot decode as UTF-8 or CP949")


def run(args):
    public = read_features(args.public_features)
    train = [row for row in public if row["split"] == "train" and row["language"] == "java"]
    choice = json.loads(args.public_report.read_text(encoding="utf-8"))["languages"]["java"]["comparison"]["selected_on_train"]
    indices = SETS[choice["features"]]
    x = np.asarray([row["features"] for row in train])[:, indices]
    y = np.asarray([row["label"] == "ai" for row in train], dtype=int)
    model = MODELS[choice["model"]]().fit(x, y)
    cutoff = float(threshold(model.predict_proba(x)[:, 1], y))

    files = sorted(args.directory.rglob("*.java"))
    samples, outcomes = [], []
    for path in files:
        relative = str(path.relative_to(args.directory))
        try:
            code, encoding, digest = read_java(path)
        except (OSError, UnicodeError) as error:
            outcomes.append({"path": relative, "error": str(error)})
            continue
        samples.append({"path": relative, "label": "human", "language": "java", "code": code,
                        "encoding": encoding, "sha256": digest})

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        for future in as_completed([pool.submit(measured, sample, args.server) for sample in samples]):
            sample, values, error = future.result()
            row = {key: sample[key] for key in ("path", "encoding", "sha256")}
            if error:
                row["error"] = error
            else:
                row["features"] = values
            outcomes.append(row)

    scored = [row for row in outcomes if "features" in row]
    if scored:
        x_external = np.asarray([row["features"] for row in scored])[:, indices]
        for row, score in zip(scored, model.predict_proba(x_external)[:, 1]):
            row["score"] = float(score)
            row["review_flag"] = bool(score >= cutoff)
    outcomes.sort(key=lambda row: row["path"])

    args.out.mkdir(parents=True, exist_ok=True)
    with (args.out / "files.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(["path", "encoding", "sha256", "error", *FEATURES, "model_score", "review_flag"])
        for row in outcomes:
            writer.writerow([row["path"], row.get("encoding", ""), row.get("sha256", ""), row.get("error", ""),
                             *row.get("features", ("",) * len(FEATURES)), row.get("score", ""),
                             row.get("review_flag", "")])
    by_directory = Counter(row["path"].split("\\", 1)[0].split("/", 1)[0]
                           for row in scored if row["review_flag"])
    report = {"corpus": str(args.directory), "label_basis": "user-confirmed human authorship",
              "files": len(files), "scored": len(scored), "not_scored": len(files) - len(scored),
              "review_flags": sum(row["review_flag"] for row in scored),
              "false_positive_rate_on_scored": sum(row["review_flag"] for row in scored) / len(scored) if scored else None,
              "selected_public_model": choice, "public_train_samples": len(train), "threshold": cutoff,
              "errors": dict(Counter(row["error"] for row in outcomes if "error" in row)),
              "flagged_by_directory": dict(by_directory),
              "highest_scored": [{"path": row["path"], "score": row["score"]}
                                 for row in sorted(scored, key=lambda row: row["score"], reverse=True)[:20]]}
    (args.out / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--public-features", type=Path, default=Path("data/origin/expanded-benchmark/java-features.csv"))
    parser.add_argument("--public-report", type=Path, default=Path("data/origin/expanded-benchmark/report.json"))
    parser.add_argument("--out", type=Path, default=Path("data/origin/sircle-java-audit"))
    parser.add_argument("--server", default="http://127.0.0.1:18080")
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()
    if not args.directory.is_dir() or args.workers < 1:
        parser.error("directory must exist and workers must be positive")
    print(json.dumps(run(args), ensure_ascii=False, indent=2))
