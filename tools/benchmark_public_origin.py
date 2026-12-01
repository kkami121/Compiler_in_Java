"""Evaluate larger public Java/Python authorship corpora with the analyzer API."""

import argparse
import csv
import hashlib
import json
import random
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from urllib.error import HTTPError, URLError

import duckdb

from compare_origin_models import compare
from evaluate_origin import FEATURES, features


def split(group):
    return "test" if hashlib.sha256(group.encode("utf-8")).digest()[0] < 51 else "train"


def oss_samples(path, language, count):
    rng = random.Random(17)
    selected = []
    eligible = 0
    with path.open(encoding="utf-8") as source:
        for line in source:
            item = json.loads(line)
            if not item.get("human_code") or not any(item.get(k) for k in ("chatgpt_code", "dsc_code", "qwen_code")):
                continue
            eligible += 1
            if len(selected) < count:
                selected.append(item)
            else:
                index = rng.randrange(eligible)
                if index < count:
                    selected[index] = item
    samples = []
    for item in selected:
        group = "OSS-forge/HumanVsAICode:" + item["hm_index"]
        for field, model in (("human_code", "CodeSearchNet"), ("chatgpt_code", "gpt-3.5-turbo"),
                             ("dsc_code", "DeepSeek-Coder-Instruct-33B"),
                             ("qwen_code", "Qwen2.5-Coder-Instruct-32B")):
            if item.get(field):
                samples.append({"path": group + ":" + field, "label": "human" if field == "human_code" else "ai",
                                "language": language, "group": group, "split": split(group),
                                "provenance": model, "code": item[field]})
    return samples, eligible


def rosetta_samples(path, language, task_limit):
    query = "SELECT task_url, target, code, \"set\" FROM read_parquet(?) WHERE language_name = ? AND code IS NOT NULL"
    rows = duckdb.execute(query, [str(path), language.title()]).fetchall()
    if task_limit:
        chosen = set(sorted({row[0] for row in rows}, key=lambda x: hashlib.sha256(x.encode()).digest())[:task_limit])
        rows = [row for row in rows if row[0] in chosen]
    samples, seen = [], set()
    for task, target, code, origin in rows:
        label = "human" if target == "Human_written" else "ai"
        # The same human solution is repeated for each AI generation set.
        key = (task, label, code)
        if key in seen:
            continue
        seen.add(key)
        # Rosetta Code HTML extraction uses NBSP for indentation.
        samples.append({"path": "H-AIRosettaMP:" + origin + ":" + task + ":" + label,
                        "label": label, "language": language, "group": task, "split": split(task),
                        "provenance": "Rosetta Code" if label == "human" else "StarCoder2; " + origin,
                        "code": code.replace("\u00a0", " ")})
    return samples


def measured(sample, server):
    for attempt in range(3):
        try:
            return sample, features(server, sample["language"], sample["code"]), None
        except (HTTPError, ValueError, KeyError) as error:
            return sample, None, type(error).__name__ + ": " + str(error)
        except (URLError, ConnectionError, TimeoutError, OSError) as error:
            if attempt == 2:
                return sample, None, type(error).__name__ + ": " + str(error)
            time.sleep(.2 * (attempt + 1))


def read_features(path):
    with path.open(newline="", encoding="utf-8") as file:
        return [{**{key: row[key] for key in ("path", "label", "language", "group", "split", "provenance")},
                 "features": tuple(float(row[name]) for name in FEATURES)} for row in csv.DictReader(file)]


def run(args):
    args.out.mkdir(parents=True, exist_ok=True)
    report_path = args.out / "report.json"
    report = (json.loads(report_path.read_text(encoding="utf-8")) if args.reuse_features else
              {"settings": {"oss_groups_per_language": args.oss_groups,
                            "rosetta_tasks_per_language": args.rosetta_tasks,
                            "workers": args.workers,
                            "rosetta_normalization": "NBSP to ASCII space"}, "languages": {}})
    for language in ("java", "python"):
        output = args.out / (language + "-features.csv")
        if args.reuse_features:
            rows = sorted(read_features(output), key=lambda row: row["path"])
            report["languages"][language]["comparison"] = compare(rows)
            report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
            print(language, "model comparison complete", flush=True)
            continue
        public = args.cache / ("HumanVsAICode-" + language + ".jsonl")
        rosetta = args.cache / "H-AIRosettaMP.parquet"
        samples, eligible = oss_samples(public, language, args.oss_groups)
        samples += rosetta_samples(rosetta, language, args.rosetta_tasks)
        errors = Counter()
        error_examples = []
        rows = []
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            jobs = [pool.submit(measured, sample, args.server) for sample in samples]
            for completed, job in enumerate(as_completed(jobs), 1):
                sample, values, error = job.result()
                if completed % 2000 == 0:
                    print(language, completed, "of", len(samples), "processed", flush=True)
                if error:
                    source = "rosetta" if sample["group"].startswith("http://rosettacode.org/") else "oss"
                    errors[(source, sample["label"], error)] += 1
                    if len(error_examples) < 10:
                        error_examples.append({"sample": sample["path"], "error": error})
                    continue
                rows.append({key: sample[key] for key in ("path", "label", "language", "group", "split", "provenance")}
                            | {"features": values})
        rows.sort(key=lambda row: row["path"])
        with output.open("w", newline="", encoding="utf-8") as file:
            writer = csv.writer(file)
            writer.writerow(["path", "label", "language", "group", "split", "provenance", *FEATURES])
            for row in rows:
                writer.writerow([row[key] for key in ("path", "label", "language", "group", "split", "provenance")]
                                + list(row["features"]))
        report["languages"][language] = {"eligible_oss_groups": eligible, "attempted": len(samples),
                                          "measured": len(rows),
                                          "errors": [{"source": source, "label": label, "reason": reason, "count": count}
                                                     for (source, label, reason), count in sorted(errors.items())],
                                          "error_examples": error_examples,
                                          "by_label": dict(Counter(row["label"] for row in rows)),
                                          "by_source": dict(Counter("rosetta" if row["group"].startswith("http://rosettacode.org/")
                                                                    else "oss" for row in rows))}
        print(language, "features", len(rows), "of", len(samples), flush=True)
        report["languages"][language]["comparison"] = compare(rows)
        report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(language, "model comparison complete", flush=True)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path("data/origin/public_cache"))
    parser.add_argument("--out", type=Path, default=Path("data/origin/expanded-benchmark"))
    parser.add_argument("--server", default="http://127.0.0.1:18080")
    parser.add_argument("--oss-groups", type=int, default=1000)
    parser.add_argument("--rosetta-tasks", type=int, default=0, help="0 evaluates every task")
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--reuse-features", action="store_true", help="recompute models from saved CSVs")
    args = parser.parse_args()
    if args.oss_groups < 1 or args.rosetta_tasks < 0 or args.workers < 1:
        parser.error("group and worker counts must be positive")
    run(args)
