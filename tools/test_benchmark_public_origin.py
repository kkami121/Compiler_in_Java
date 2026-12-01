import json
import tempfile
import unittest
from pathlib import Path

import duckdb

from benchmark_public_origin import oss_samples, rosetta_samples


class PublicOriginTest(unittest.TestCase):
    def test_paired_sampling_and_rosetta_deduplication(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "oss.jsonl"
            with source.open("w", encoding="utf-8") as file:
                for index in range(3):
                    file.write(json.dumps({"hm_index": str(index), "human_code": "human",
                                           "chatgpt_code": "ai", "dsc_code": "", "qwen_code": ""}) + "\n")
            samples, eligible = oss_samples(source, "java", 2)
            self.assertEqual((eligible, len(samples), len({row["group"] for row in samples})), (3, 4, 2))
            self.assertEqual({row["label"] for row in samples}, {"human", "ai"})

            parquet = root / "rosetta.parquet"
            duckdb.execute("CREATE TABLE sample(task_url VARCHAR, target VARCHAR, code VARCHAR, \"set\" VARCHAR, language_name VARCHAR)")
            duckdb.executemany("INSERT INTO sample VALUES (?, ?, ?, ?, ?)", [
                ("task", "Human_written", "a\u00a0b", "Java_from_C++", "Java"),
                ("task", "Human_written", "a\u00a0b", "Java_from_Go", "Java"),
                ("task", "Ai_generated", "c\u00a0d", "Java_from_C++", "Java")])
            duckdb.execute("COPY sample TO ? (FORMAT PARQUET)", [str(parquet)])
            rosetta = rosetta_samples(parquet, "java", 0)
            self.assertEqual(len(rosetta), 2)
            self.assertEqual({row["code"] for row in rosetta}, {"a b", "c d"})


if __name__ == "__main__":
    unittest.main()
