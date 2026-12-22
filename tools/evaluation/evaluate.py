"""Evaluate the checked-out analyzer. Never update the reference automatically."""
import argparse
import hashlib
import json
import sys
from pathlib import Path

import models
from controls import controls
from corpora import ROOT, HERE, SOURCES
from measure import measure

BASELINE = HERE / 'baseline.json'


def corpus_id():
    return hashlib.sha256(json.dumps(SOURCES, sort_keys=True).encode()).hexdigest()


def regressions(current, previous, quick=False):
    errors = []
    if current['rules'] != previous['rules']:
        errors.append('Rule catalog changed')
    if current['experiments']['controls']['rules'].keys() != current['rules'].keys():
        errors.append('Missing rule controls')
    if not quick:
        if current['sources'] != previous['sources']:
            errors.append('Corpus revisions changed')
        if current['experiments'].keys() != previous['experiments'].keys():
            errors.append('Corpus inventory changed')
    for name, before in previous['experiments'].items():
        if name not in current['experiments']:
            continue
        after = current['experiments'][name]
        if before['files'] != after['files'] or before['rules'].keys() != after['rules'].keys():
            errors.append(name + ': cohort changed')
        if after['incomplete'] > before['incomplete']:
            errors.append(name + ': more parse/lex errors')
        for rule, old in before['rules'].items():
            if rule not in after['rules']:
                continue
            new = after['rules'][rule]
            if any(new[a]+new[b] != old[a]+old[b] for a, b in [('tp','fn'), ('tn','fp')]):
                errors.append(f'{name}/{rule}: labels changed')
            for key, worse in [('tp', new['tp'] < old['tp']), ('fp', new['fp'] > old['fp'])]:
                if worse:
                    errors.append(f'{name}/{rule}: {key} {old[key]} -> {new[key]}')
        for rule, count in after['alerts'].items():
            old = before['alerts'].get(rule, 0)
            if count > old:
                errors.append(f'{name}/{rule}: alerts {old} -> {count}')
    if quick:
        return errors
    new_metrics = current['models']['metrics']
    old_metrics = previous['models']['metrics']
    if new_metrics.keys() != old_metrics.keys():
        errors.append('Model or prompt inventory changed')
    for key in new_metrics.keys() & old_metrics.keys():
        row, old = new_metrics[key], old_metrics[key]
        if any(row[k] != old[k] for k in ('positives', 'negatives', 'id')):
            errors.append(key + ': model revision or case counts changed')
        if row['incomplete']:
            errors.append(key + ': incomplete trials')
        for k, worse in [('detected', row['detected'] < old['detected']),
                         ('false_alarms', row['false_alarms'] > old['false_alarms']),
                         ('cost_micros', row['cost_micros'] > old['cost_micros'])]:
            if worse:
                errors.append(f'{key}: {k} {old[k]} -> {row[k]}')
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, default=BASELINE)
    parser.add_argument('--quick', action='store_true', help='Run only offline rule controls')
    parser.add_argument('--overlay', type=Path, help=argparse.SUPPRESS)
    parser.add_argument('--llm', choices=['recorded','local','isolated','auto'], default='recorded')
    args = parser.parse_args()
    previous = json.loads(args.baseline.read_text(encoding='utf-8'))
    catalog, result = measure('controls', controls(), args.overlay)
    current = dict(rules=catalog, experiments={'controls': result}, sources=corpus_id())
    if not args.quick:
        from report import markdown
        stale = previous['models']['suite'] != models.digest()
        mode = args.llm
        if mode == 'auto':
            mode = 'isolated' if stale else 'recorded'
        if mode == 'recorded' and stale:
            parser.error('LLM suite changed. Rebuild review-api and use --llm local or isolated.')
        for name in SOURCES:
            rules, result = measure(name, overlay=args.overlay)
            if catalog != rules:
                raise ValueError('Inconsistent rule catalog')
            current['experiments'][name] = result
        print('LLM results:', mode, flush=True)
        current['models'] = previous['models'] if mode == 'recorded' else models.live(mode == 'isolated')
        (ROOT / 'target/evaluation-candidate.json').write_text(
            json.dumps(current, indent=2, sort_keys=True)+'\n', encoding='utf-8', newline='\n')
        (ROOT / 'docs/evaluation.md').write_text(markdown(current), encoding='utf-8', newline='\n')
    errors = regressions(current, previous, args.quick)
    for reason in errors:
        print('REGRESSION:', reason, file=sys.stderr)
    if errors:
        return 1
    print('Evaluation passed')
    return 0


if __name__ == '__main__':
    sys.exit(main())
