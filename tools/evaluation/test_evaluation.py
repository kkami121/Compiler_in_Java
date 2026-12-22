import copy
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from corpora import ROOT, HERE
from evaluate import BASELINE, main, regressions
from measure import score
import models
from report import rate


class EvaluationTest(unittest.TestCase):
    def setUp(self):
        self.reference = json.loads(BASELINE.read_text(encoding='utf-8'))
        self.current = copy.deepcopy(self.reference)

    def test_one_vote_per_labeled_file_and_rule(self):
        data = io.StringIO('{"hits":{"a":4,"b":2},"errors":0}\n{"hits":{"b":1},"errors":1}\n')
        result = score(data, [('a', True), ('a', False)])
        self.assertEqual(result['rules'], {'a': dict(tp=1, tn=1, fp=0, fn=0)})
        self.assertEqual(result['incomplete'], 1)
        self.assertEqual(rate(0, 0), '—')
        self.assertEqual(rate(0, 3), '0.0%')

    def test_unlabeled_alerts_keep_multiplicity(self):
        result = score(io.StringIO('{"hits":{"b":3},"errors":0}\n'), [(None, None)])
        self.assertEqual(result['alerts'], {'b': 3})
        self.assertEqual(result['rules'], {})

    def test_silent_data_loss_and_extra_alerts_fail(self):
        exp = self.current['experiments']
        del exp['juliet']
        exp['java']['rules']['sql-injection']['fp'] += 1
        exp['jdk']['alerts']['new'] = 1
        exp['cpython']['incomplete'] += 1
        errors = '\n'.join(regressions(self.current, self.reference))
        for message in ['inventory', 'labels changed', 'sql-injection: fp', 'jdk/new', 'cpython']:
            self.assertIn(message, errors)

    def test_model_regression_and_timeout(self):
        row = self.current['models']['metrics']['qwen2.5-coder:1.5b/review-v1']
        row['detected'] -= 1
        row['cost_micros'] += 1
        row['incomplete'] += 1
        self.current['models']['metrics']['qwen2.5-coder:0.5b/review-v1']['false_alarms'] += 1
        errors = '\n'.join(regressions(self.current, self.reference))
        for message in ['detected', 'false_alarms', 'cost_micros', 'incomplete trials']:
            self.assertIn(message, errors)

    def test_requires_complete_model_trials(self):
        with self.assertRaisesRegex(ValueError, 'Incomplete'):
            models.aggregate([])
        row = dict(case='null-clean', model=next(iter(models.MODELS)),
                   prompt=models.PROMPTS[0], positive=False)
        with self.assertRaisesRegex(ValueError, 'duplicate'):
            models.aggregate([row, row])

    def test_stale_prompt_cannot_reuse_recorded_results(self):
        controls = self.current['experiments']['controls']
        with patch.object(sys, 'argv', ['evaluate.py']), \
                patch('evaluate.measure', return_value=(self.current['rules'], controls)), \
                patch.object(models, 'digest', return_value='changed'), \
                patch.object(sys, 'stderr', new_callable=io.StringIO) as stderr:
            with self.assertRaises(SystemExit) as failure:
                main()
            self.assertEqual(failure.exception.code, 2)
            self.assertIn('LLM suite changed', stderr.getvalue())

    def test_failed_trials_do_not_count_as_clean_or_detected(self):
        rows = [dict(model=model, prompt=prompt, case=key, positive=key.endswith('-issue'),
                     status='timeout' if key.startswith('null-') else 'completed',
                     calls=1, ms=100, topic=True, alert=True, inputTokens=10, outputTokens=20,
                     costMicrosUsd=0, estimatedUsage=False)
                for model in models.MODELS for prompt in models.PROMPTS for key in models.CASES]
        for entry in models.aggregate(rows)['metrics'].values():
            self.assertEqual((entry['detected'], entry['false_alarms'], entry['incomplete']), (5, 5, 2))
            self.assertEqual((entry['positives'], entry['negatives']), (6, 6))

    def test_sql_mutation_fails_real_gate(self):
        # Compile only a temporary copy. The production tree and target/classes stay intact.
        source = ROOT / 'src/main/java/io/github/kkami121/codeanalyzer/analysis/SecurityRules.java'
        statement = 'sqlInjection(ctx, call, method);'
        body = source.read_text(encoding='utf-8')
        self.assertEqual(body.count(statement), 1)
        check = [sys.executable, str(HERE / 'evaluate.py'), '--quick']
        subprocess.run(check, check=True)
        with tempfile.TemporaryDirectory() as temp:
            mutant = Path(temp) / source.name
            mutant.write_text(body.replace(statement, '/* deliberate regression */'), encoding='utf-8')
            subprocess.run(['javac', '-encoding', 'UTF-8', '-cp', str(ROOT / 'target/classes'),
                            '-d', temp, str(mutant)], check=True)
            result = subprocess.run([*check, '--overlay', temp], capture_output=True, text=True)
            self.assertEqual(result.returncode, 1, result.stderr)
            self.assertIn('REGRESSION: controls/sql-injection: tp 1 -> 0', result.stderr)
            print('Expected exit 1:', result.stderr.strip())


if __name__ == '__main__':
    unittest.main()
