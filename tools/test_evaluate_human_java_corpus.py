import tempfile
import unittest
from pathlib import Path

from evaluate_human_java_corpus import read_java


class ReadJavaTest(unittest.TestCase):
    def test_utf8_and_cp949_are_read_without_replacement(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "Sample.java"
            for encoding in ("utf-8", "cp949"):
                source.write_bytes("// 한글\nclass Sample {}".encode(encoding))
                code, detected, digest = read_java(source)
                self.assertIn("한글", code)
                self.assertEqual(detected, "utf-8-sig" if encoding == "utf-8" else "cp949")
                self.assertEqual(len(digest), 64)


if __name__ == "__main__":
    unittest.main()
