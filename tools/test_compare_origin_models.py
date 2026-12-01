import unittest
import random

from compare_origin_models import threshold


class ThresholdTest(unittest.TestCase):
    def test_limits_human_false_positives(self):
        scores = [.1, .2, .8, .9]
        labels = [0, 0, 1, 1]
        cutoff = threshold(scores, labels, 0)
        self.assertEqual(0, sum(s >= cutoff for s, y in zip(scores, labels) if y == 0))
        self.assertEqual(2, sum(s >= cutoff for s, y in zip(scores, labels) if y == 1))

    def test_fast_threshold_matches_brute_force_with_ties(self):
        rng = random.Random(17)
        for _ in range(100):
            scores = [rng.randrange(5) / 10 for _ in range(12)]
            labels = [0, 1] + [rng.randrange(2) for _ in range(10)]
            for budget in (0, .1, .2, .5):
                candidates = sorted(set(scores)) + [max(scores) + 1]
                human = sum(y == 0 for y in labels)
                eligible = [cutoff for cutoff in candidates
                            if sum(s >= cutoff and y == 0 for s, y in zip(scores, labels)) / human <= budget]
                expected = max(eligible, key=lambda cutoff: (
                    sum(s >= cutoff and y == 1 for s, y in zip(scores, labels)), -cutoff))
                self.assertEqual(expected, threshold(scores, labels, budget))


if __name__ == "__main__":
    unittest.main()
