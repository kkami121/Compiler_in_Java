import unittest

from evaluate_origin import FEATURES, evaluate


class EvaluationTest(unittest.TestCase):
    def row(self, label, split, group, value):
        return {"label": label, "split": split, "group": group,
                "features": (value,) + (0,) * (len(FEATURES) - 1)}

    def test_separate_groups_and_no_false_flags(self):
        rows = [self.row("human", "train", "h1", 0), self.row("ai", "train", "a1", 10),
                self.row("human", "test", "h2", 1), self.row("ai", "test", "a2", 11)]
        result = evaluate(rows)["test_by_max_train_false_positive_rate"]["0"]
        self.assertEqual(0, result["false_positive"])
        self.assertEqual(1, result["true_positive"])

    def test_rejects_shared_group(self):
        rows = [self.row("human", "train", "shared", 0), self.row("ai", "train", "a1", 10),
                self.row("human", "test", "shared", 1), self.row("ai", "test", "a2", 9)]
        with self.assertRaisesRegex(ValueError, "overlap"):
            evaluate(rows)


if __name__ == "__main__":
    unittest.main()
