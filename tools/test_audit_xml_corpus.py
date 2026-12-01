import csv
import hashlib
import tempfile
import unittest
from pathlib import Path

from audit_xml_corpus import audit, write_manifest


class AuditXmlCorpusTest(unittest.TestCase):
    def test_reports_invalid_xml_and_writes_human_manifest(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            valid = root / "ok.xml"
            valid.write_text("<html><script>let x = 1;</script></html>", encoding="utf-8")
            (root / "bad.xml").write_text("<html>", encoding="utf-8")
            result = audit(root)
            self.assertEqual((result["files"], result["well_formed"], result["script_elements"]), (2, 1, 1))
            self.assertEqual(result["invalid"][0]["path"], "bad.xml")
            manifest = root / "manifest.csv"
            write_manifest(root, manifest)
            with manifest.open(encoding="utf-8", newline="") as file:
                rows = list(csv.DictReader(file))
            self.assertEqual(len(rows), 2)
            self.assertEqual(rows[1]["label"], "human")
            self.assertEqual(rows[1]["sha256"], hashlib.sha256(valid.read_bytes()).hexdigest())


if __name__ == "__main__":
    unittest.main()
