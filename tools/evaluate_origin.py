"""Extract code features and evaluate a review-queue baseline from labeled samples."""

import argparse
import csv
import json
from pathlib import Path
from urllib.request import Request, urlopen


FEATURES = ("token_count", "identifier_ratio", "literal_ratio", "comment_ratio",
            "code_lines", "function_count", "average_complexity", "max_nesting")


def api(base, route, language, code):
    body = json.dumps({"language": language, "code": code}).encode("utf-8")
    request = Request(base.rstrip("/") + route, body, {"Content-Type": "application/json"})
    with urlopen(request, timeout=30) as response:
        return json.load(response)


def features(base, language, code):
    tokens = api(base, "/tokenize", language, code)
    metrics = api(base, "/metrics", language, code)
    if tokens["errors"] or metrics["lexErrorCount"]:
        raise ValueError("lexical errors")
    code_tokens = [t for t in tokens["tokens"] if t["kind"] not in ("COMMENT", "NEWLINE", "INDENT", "DEDENT")]
    count = len(code_tokens)
    if count == 0:
        raise ValueError("no code tokens")
    kinds = [t["kind"] for t in code_tokens]
    lines = metrics["lines"]
    return (count, kinds.count("IDENTIFIER") / count,
            sum(k.endswith("_LITERAL") for k in kinds) / count,
            lines["comment"] / max(1, lines["code"]), lines["code"],
            len(metrics["functions"]), metrics["averageCyclomaticComplexity"], metrics["maxNestingDepth"])


def score(row, mean, scale, human, ai):
    normalized = [(value - center) / width for value, center, width in zip(row, mean, scale)]
    return sum((value - h) ** 2 - (value - a) ** 2
               for value, h, a in zip(normalized, human, ai))


def evaluate(rows):
    train = [r for r in rows if r["split"] == "train"]
    test = [r for r in rows if r["split"] == "test"]
    for split, subset in (("train", train), ("test", test)):
        if {r["label"] for r in subset} != {"human", "ai"}:
            raise ValueError(split + " needs both human and ai samples")
    if {r["group"] for r in train} & {r["group"] for r in test}:
        raise ValueError("train and test groups overlap")
    mean = [sum(r["features"][i] for r in train) / len(train) for i in range(len(FEATURES))]
    scale = [(sum((r["features"][i] - mean[i]) ** 2 for r in train) / len(train)) ** .5 or 1
             for i in range(len(FEATURES))]
    centers = {}
    for label in ("human", "ai"):
        subset = [r for r in train if r["label"] == label]
        centers[label] = [sum((r["features"][i] - mean[i]) / scale[i] for r in subset) / len(subset)
                          for i in range(len(FEATURES))]
    scored_train = [(score(r["features"], mean, scale, centers["human"], centers["ai"]), r["label"])
                    for r in train]
    # Review thresholds are fixed using training data only. No test labels influence them.
    candidates = sorted({s for s, _ in scored_train})
    candidates.append(max(candidates) + 1)
    points = {}
    human_train = sum(label == "human" for _, label in scored_train)
    for budget in (0, .05, .10, .20):
        eligible = [t for t in candidates if
                    sum(s >= t and label == "human" for s, label in scored_train) / human_train <= budget]
        threshold = max(eligible, key=lambda t: (
            sum(s >= t and label == "ai" for s, label in scored_train), -t))
        counts = {"true_positive": 0, "false_positive": 0, "true_negative": 0, "false_negative": 0}
        for row in test:
            flagged = score(row["features"], mean, scale, centers["human"], centers["ai"]) >= threshold
            key = ("true_positive" if flagged else "false_negative") if row["label"] == "ai" else (
                "false_positive" if flagged else "true_negative")
            counts[key] += 1
        counts["human_false_positive_rate"] = counts["false_positive"] / (counts["false_positive"] + counts["true_negative"])
        counts["ai_recall"] = counts["true_positive"] / (counts["true_positive"] + counts["false_negative"])
        points[str(budget)] = counts
    medians = {}
    for label in ("human", "ai"):
        subset = [r for r in train if r["label"] == label]
        medians[label] = {name: sorted(r["features"][i] for r in subset)[len(subset) // 2]
                          for i, name in enumerate(FEATURES)}
    return {"train_samples": len(train), "test_samples": len(test),
            "train_feature_medians": medians, "test_by_max_train_false_positive_rate": points}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="CSV with path,label,language,group,split,provenance")
    parser.add_argument("--server", default="http://127.0.0.1:8080")
    parser.add_argument("--features-out", type=Path, default=Path("origin-features.csv"))
    args = parser.parse_args()
    rows = []
    with args.manifest.open(newline="", encoding="utf-8") as file:
        reader = csv.DictReader(file)
        required = {"path", "label", "language", "group", "split", "provenance"}
        if not reader.fieldnames or not required <= set(reader.fieldnames):
            parser.error("manifest needs " + ", ".join(sorted(required)))
        for item in reader:
            if item["label"] not in ("human", "ai") or item["split"] not in ("train", "test"):
                parser.error("label must be human/ai and split must be train/test")
            if not item["group"] or not item["provenance"]:
                parser.error("every sample needs group and provenance")
            path = (args.manifest.parent / item["path"]).resolve()
            code = path.read_text(encoding="utf-8")
            try:
                values = features(args.server, item["language"], code)
            except ValueError as error:
                parser.error(str(path) + ": " + str(error))
            rows.append({**item, "features": values})
    if not rows:
        parser.error("manifest has no samples")
    with args.features_out.open("w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(["path", "label", "language", "group", "split", "provenance", *FEATURES])
        for row in rows:
            writer.writerow([row[k] for k in ("path", "label", "language", "group", "split", "provenance")]
                            + list(row["features"]))
    print(json.dumps(evaluate(rows), indent=2))


if __name__ == "__main__":
    main()
