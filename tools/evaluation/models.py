"""Evaluate the real local LLM pipeline. Only self-authored fixed cases enter Ollama."""
from collections import defaultdict
from contextlib import contextmanager
import hashlib
import json
import math
import statistics
import subprocess
import time
import uuid

from corpora import ROOT

MODELS = {'qwen2.5-coder:0.5b': '4ff64a7f502a', 'qwen2.5-coder:1.5b': 'd7372fd82851'}
PROMPTS = ('review-v1', 'review-v2-eval')
CASES = {f'{case}-{kind}' for case in ('ratio', 'first', 'permission', 'null', 'bounds', 'expired')
         for kind in ('issue', 'clean')}
IMAGE = 'ollama/ollama@sha256:d77166071334b4e4f1047054cbf9492e444b2d34dcd4b4dea571ef3aeeed896d'


def digest():
    files = [ROOT / 'review-api/src/test/java/io/github/kkami121/review/PromptTrial.java',
             ROOT / 'review-api/src/main/resources/llm/review-v1.txt',
             ROOT / 'review-api/src/main/resources/llm/findings-v1.json']
    service = ROOT / 'review-api/src/main/java/io/github/kkami121/review'
    files.extend(sorted(service.glob('Llm*.java')))
    spec = json.dumps([MODELS, PROMPTS, IMAGE], sort_keys=True).encode()
    return hashlib.sha256(b'\0'.join([spec] + [p.read_bytes().replace(b'\r\n', b'\n')
                                             for p in files])).hexdigest()


def aggregate(observations):
    groups = defaultdict(dict)
    for row in observations:
        model, prompt, key = row['model'], row['prompt'], row['case']
        if model not in MODELS or prompt not in PROMPTS or key not in CASES:
            raise ValueError('Unknown LLM experiment')
        if row['positive'] != key.endswith('-issue') or key in groups[model, prompt]:
            raise ValueError('Mislabeled or duplicate LLM case')
        groups[model, prompt][key] = row
    metrics = {}
    for model, model_id in MODELS.items():
        for prompt in PROMPTS:
            group = groups[model, prompt]
            if group.keys() != CASES:
                raise ValueError(f'Incomplete LLM experiment: {model} {prompt}')
            rows = list(group.values())
            ok = [r for r in rows if r['status'] == 'completed' and r['calls'] > 0]
            durations = sorted(r['ms'] for r in rows)
            metrics[model + '/' + prompt] = dict(
                id=model_id, positives=sum(r['positive'] for r in rows),
                negatives=sum(not r['positive'] for r in rows),
                detected=sum(r['positive'] and r['topic'] and r['alert'] for r in ok),
                false_alarms=sum(not r['positive'] and r['alert'] for r in ok),
                incomplete=len(rows)-len(ok), calls=sum(r['calls'] for r in rows),
                tokens=sum(r['inputTokens'] + r['outputTokens'] for r in rows),
                estimated=sum(r['estimatedUsage'] for r in rows),
                cost_micros=sum(r['costMicrosUsd'] for r in rows),
                median_ms=statistics.median(durations), p95_ms=durations[math.ceil(.95 * len(rows)) - 1])
    return {'suite': digest(), 'metrics': metrics}


def docker(*args, timeout=1200):
    return subprocess.check_output(['docker', *args], text=True, encoding='utf-8', timeout=timeout)


@contextmanager
def server(isolated):
    if not isolated:
        yield 'code-review-local_default', 'code-review-local-ollama-1'
        return
    name = 'review-eval-' + uuid.uuid4().hex
    docker('network', 'create', name)
    try:
        container = docker('run', '--rm', '-d', '--name', name, '--network', name,
                           '--network-alias', 'ollama', '-e', 'OLLAMA_NO_CLOUD=1',
                           '-e', 'OLLAMA_CONTEXT_LENGTH=4096', '-e', 'OLLAMA_NUM_PARALLEL=1', IMAGE).strip()
        try:
            for _ in range(30):
                try:
                    docker('exec', container, 'ollama', 'list', timeout=5)
                    break
                except subprocess.CalledProcessError:
                    time.sleep(1)
            for tag in MODELS:
                subprocess.run(['docker', 'exec', container, 'ollama', 'pull', tag],
                               check=True, timeout=1200, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
            yield name, container
        finally:
            docker('stop', container)
    finally:
        docker('network', 'rm', name)


def live(isolated):
    target = ROOT / 'review-api/target'
    if not (target / 'review-api.jar').is_file() or not (target / 'test-classes').is_dir():
        raise ValueError('Build review-api including test classes before running local models')
    rows = []
    with server(isolated) as (network, container):
        installed = {line.split()[0]: line.split()[1]
                     for line in docker('exec', container, 'ollama', 'list').splitlines()[1:] if line.strip()}
        for tag, model_id in MODELS.items():
            if installed.get(tag) != model_id:
                raise ValueError(f'Expected {tag} at {model_id}; check ollama list')
            print('Running local PR cases:', tag, flush=True)
            raw = docker('run', '--rm', '--read-only', '--network', network, '--cap-drop', 'ALL',
                         '--user', '10001', '--tmpfs', '/tmp', '-v', str(target) + ':/eval:ro',
                         'eclipse-temurin:17-jdk', 'java', '-Dloader.path=/eval/test-classes/',
                         '-Dloader.main=io.github.kkami121.review.PromptTrial', '-cp', '/eval/review-api.jar',
                         'org.springframework.boot.loader.launch.PropertiesLauncher', tag, timeout=2700)
            rows.extend(json.loads(line) for line in raw.splitlines() if line.strip())
    return aggregate(rows)
