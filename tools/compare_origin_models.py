"""Compare review signals with grouped training folds and one held-out test."""

import csv
import json
import sys
from collections import defaultdict

import numpy as np
from sklearn.ensemble import RandomForestClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import GroupKFold
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

from evaluate_origin import FEATURES


SETS = {"all": list(range(len(FEATURES))),
        "style": [1, 2, 3, 6, 7], "size": [0, 4, 5]}
MODELS = {"logistic": lambda: make_pipeline(StandardScaler(), LogisticRegression(max_iter=1000)),
          "forest": lambda: RandomForestClassifier(n_estimators=100, min_samples_leaf=3, random_state=17)}


def threshold(scores, labels, budget=.10):
    ranked = sorted(zip(scores, labels), key=lambda item: item[0], reverse=True)
    human = sum(label == 0 for label in labels)
    cutoff = ranked[0][0] + 1
    flagged_human = 0
    index = 0
    while index < len(ranked):
        score = ranked[index][0]
        while index < len(ranked) and ranked[index][0] == score:
            flagged_human += ranked[index][1] == 0
            index += 1
        if flagged_human / human > budget:
            break
        cutoff = score
    return cutoff


def counts(labels, flags):
    tp = int(sum(y == 1 and flag for y, flag in zip(labels, flags)))
    fp = int(sum(y == 0 and flag for y, flag in zip(labels, flags)))
    humans = int(sum(y == 0 for y in labels))
    ai = len(labels) - humans
    return {"human_false_positives": fp, "human_total": humans, "ai_detected": tp, "ai_total": ai,
            "human_false_positive_rate": fp / humans if humans else None,
            "ai_recall": tp / ai if ai else None}


def source(row):
    return "rosetta" if row["group"].startswith("http://rosettacode.org/") else "human_vs_ai_code"


def model_source(row):
    if row["label"] == "human":
        return source(row) + ":human"
    for name in ("StarCoder2", "gpt-3.5-turbo", "DeepSeek-Coder-Instruct-33B", "Qwen2.5-Coder-Instruct-32B"):
        if name in row["provenance"] or (name == "StarCoder2" and source(row) == "rosetta"):
            return name
    return "unknown"


def paired_features(rows):
    output = {}
    for origin in ("rosetta", "human_vs_ai_code"):
        groups = defaultdict(list)
        for row in rows:
            if source(row) == origin:
                groups[row["group"]].append(row)
        differences = []
        for group in groups.values():
            human = [r for r in group if r["label"] == "human"]
            ai = [r for r in group if r["label"] == "ai"]
            if human and ai:
                differences.append(np.mean([r["features"] for r in ai], axis=0) - human[0]["features"])
        values = np.asarray(differences)
        if not len(values):
            continue
        output[origin] = {name: {"median_ai_minus_human": round(float(np.median(values[:, i])), 3),
                                 "ai_higher_groups": int(sum(values[:, i] > 0)), "groups": len(values)}
                          for i, name in enumerate(FEATURES)}
    return output


def compare(rows):
    train = [r for r in rows if r["split"] == "train"]
    test = [r for r in rows if r["split"] == "test"]
    if not train or not test or {r["group"] for r in train} & {r["group"] for r in test}:
        raise ValueError("need disjoint train and test groups")
    x = np.asarray([r["features"] for r in train], dtype=float)
    y = np.asarray([r["label"] == "ai" for r in train], dtype=int)
    groups = [r["group"] for r in train]
    candidates = []
    for feature_set, indices in SETS.items():
        for model_name, factory in MODELS.items():
            fold_labels, fold_flags = [], []
            for fit, validation in GroupKFold(n_splits=5).split(x, y, groups):
                model = factory().fit(x[fit][:, indices], y[fit])
                fit_scores = model.predict_proba(x[fit][:, indices])[:, 1]
                cutoff = threshold(fit_scores, y[fit])
                fold_labels.extend(y[validation])
                fold_flags.extend(model.predict_proba(x[validation][:, indices])[:, 1] >= cutoff)
            result = counts(fold_labels, fold_flags)
            candidates.append({"features": feature_set, "model": model_name, "cross_validation": result})
    # Select on grouped training folds only; held-out labels are used for reporting once.
    winner = max((c for c in candidates if c["cross_validation"]["human_false_positive_rate"] <= .10),
                 key=lambda c: c["cross_validation"]["ai_recall"], default=None)
    if winner is None:
        winner = min(candidates, key=lambda c: (c["cross_validation"]["human_false_positive_rate"],
                                                 -c["cross_validation"]["ai_recall"]))
    indices = SETS[winner["features"]]
    model = MODELS[winner["model"]]().fit(x[:, indices], y)
    cutoff = threshold(model.predict_proba(x[:, indices])[:, 1], y)
    xt = np.asarray([r["features"] for r in test], dtype=float)
    flags = model.predict_proba(xt[:, indices])[:, 1] >= cutoff
    by_source = {}
    for name in sorted({model_source(r) for r in test}):
        positions = [i for i, r in enumerate(test) if model_source(r) == name]
        by_source[name] = counts([test[i]["label"] == "ai" for i in positions], flags[positions])
    return {"paired_feature_differences_on_train": paired_features(train),
            "grouped_cross_validation": candidates,
            "selected_on_train": {"features": winner["features"], "model": winner["model"],
                                  "cross_validation": winner["cross_validation"]},
            "held_out_test": counts([r["label"] == "ai" for r in test], flags),
            "held_out_by_source": by_source}


if __name__ == "__main__":
    with open(sys.argv[1] if len(sys.argv) > 1 else "data/origin/features.csv", newline="", encoding="utf-8") as file:
        records = [{**r, "features": np.array([float(r[name]) for name in FEATURES])} for r in csv.DictReader(file)]
    print(json.dumps(compare(records), indent=2))
