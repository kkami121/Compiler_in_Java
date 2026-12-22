"""Batch rule evaluation. Drop all code and locations before returning metrics."""
import collections
import json
import os
import subprocess
import tempfile

from corpora import ROOT, HERE, samples


def score(output, cases):
    groups = collections.defaultdict(lambda: dict(tp=0, fp=0, fn=0, tn=0))
    alerts = collections.Counter()
    incomplete = 0
    for rule, truth in cases:
        row = json.loads(output.readline())
        incomplete += int(row['errors'] > 0)
        if rule is None:
            alerts.update(row['hits'])
        else:
            hit = row['hits'].get(rule, 0) > 0
            bucket = ('tp' if hit else 'fn') if truth else ('fp' if hit else 'tn')
            groups[rule][bucket] += 1
    if output.readline() or not cases:
        raise ValueError('Unexpected number of analyzer responses')
    return dict(files=len(cases), incomplete=incomplete, rules=dict(groups), alerts=dict(alerts))


def measure(name, inputs=None, overlay=None):
    classes = ROOT / 'target/classes'
    cp = str(classes) if not overlay else str(overlay) + os.pathsep + str(classes)
    cmd = ['java', '-Xmx1200m', '-Dfile.encoding=UTF-8', '-cp', cp, str(HERE / 'Measure.java')]
    cases = []
    with tempfile.TemporaryFile() as output:
        with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=output) as proc:
            for ext, code, rule, truth in samples(name) if inputs is None else inputs:
                cases.append((rule, truth))
                record = json.dumps({'ext': ext, 'code': code}, ensure_ascii=False)
                proc.stdin.write((record + '\n').encode('utf-8'))
            proc.stdin.close()
            if proc.wait() != 0:
                raise RuntimeError('Analyzer failed: ' + name)
        output.seek(0)
        catalog = json.loads(output.readline())
        result = score(output, cases)
    if set(result['rules']) - catalog.keys():
        raise ValueError('Unknown rule IDs')
    print(f"{name}: {result['files']} samples, {result['incomplete']} with parse/lex errors", flush=True)
    return catalog, result
