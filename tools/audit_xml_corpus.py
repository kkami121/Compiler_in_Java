"""Audit an XML corpus without treating XML as a supported analyzer language."""

import argparse
import csv
import hashlib
import json
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree


def audit(root):
    files = sorted(root.rglob("*.xml"))
    results = {"files": len(files), "bytes": 0, "well_formed": 0,
               "invalid": [], "root_elements": Counter(), "script_files": 0,
               "script_elements": 0, "script_characters": 0}
    for path in files:
        results["bytes"] += path.stat().st_size
        try:
            tree = ElementTree.parse(path)
        except (ElementTree.ParseError, UnicodeError) as error:
            results["invalid"].append({"path": str(path.relative_to(root)), "error": str(error)})
            continue
        results["well_formed"] += 1
        root_tag = tree.getroot().tag
        results["root_elements"][root_tag] += 1
        scripts = [element for element in tree.iter()
                   if element.tag.rsplit("}", 1)[-1].lower() == "script"]
        results["script_files"] += bool(scripts)
        results["script_elements"] += len(scripts)
        results["script_characters"] += sum(len("".join(element.itertext())) for element in scripts)
    results["root_elements"] = dict(results["root_elements"].most_common())
    return results


def write_manifest(root, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as file:
        writer = csv.writer(file)
        writer.writerow(("path", "label", "language", "provenance", "sha256"))
        for source in sorted(root.rglob("*.xml")):
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            writer.writerow((str(source), "human", "xml", "user-confirmed human authorship", digest))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--manifest-out", type=Path)
    args = parser.parse_args()
    if not args.directory.is_dir():
        parser.error("directory does not exist")
    report = audit(args.directory)
    encoded = json.dumps(report, ensure_ascii=False, indent=2)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(encoded + "\n", encoding="utf-8")
    if args.manifest_out:
        write_manifest(args.directory, args.manifest_out)
    print(encoded)
