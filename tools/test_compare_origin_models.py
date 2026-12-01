import unittest

from compare_origin_models import threshold


class ThresholdTest(unittest.TestCase):
    def test_limits_human_false_positives(self):
        scores = [.1, .2, .8, .9]
        labels = [0, 0, 1, 1]
        cutoff = threshold(scores, labels, 0)
        self.assertEqual(0, sum(s >= cutoff for s, y in zip(scores, labels) if y == 0))
        self.assertEqual(2, sum(s >= cutoff for s, y in zip(scores, labels) if y == 1))


if __name__ == "__main__":
    unittest.main()
