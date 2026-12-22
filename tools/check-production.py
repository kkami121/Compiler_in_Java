"""Smoke-test the production overlay in an isolated Compose project with throwaway credentials."""
import hashlib
import http.client
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parent.parent


def digest(key):
    return hashlib.sha256(key.encode()).hexdigest()


def main():
    project = 'review-check-' + secrets.token_hex(6)
    key, monitor, marker = (secrets.token_hex(24) for _ in range(3))
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    env = {k: v for k, v in os.environ.items() if not k.startswith(('REVIEW_', 'COMPOSE_'))}
    env.update(REVIEW_DB_PASSWORD=secrets.token_hex(24), REVIEW_QUEUE_KEY=secrets.token_hex(32),
               REVIEW_KEY_HASHES=digest(key), REVIEW_METRICS_KEY_HASH=digest(monitor), REVIEW_PORT=str(port),
               REVIEW_LLM_CLOUD_TOKEN=secrets.token_hex(32), REVIEW_SYNC_BYTES='4096')

    def run(*args):
        return subprocess.check_output(args, cwd=ROOT, env=env, encoding='utf-8', errors='replace', timeout=900)

    def request(path, auth=None, body=None, expected=200):
        conn = http.client.HTTPConnection('127.0.0.1', port, timeout=35)
        headers = {'Content-Type': 'application/json'}
        if auth:
            headers['X-API-Key'] = auth
        try:
            conn.request('POST' if body else 'GET', '/v1/' + path, body, headers)
            res = conn.getresponse()
            if res.status != expected:
                raise RuntimeError(f'{path}: expected {expected}, got {res.status}')
            return json.loads(res.read())
        finally:
            conn.close()

    with tempfile.TemporaryDirectory() as tmp:
        empty = Path(tmp) / 'empty.env'
        empty.touch()
        compose = ['docker', 'compose', '--env-file', str(empty), '-p', project,
                   '-f', 'compose.review.yml', '-f', 'compose.prod.yml']
        try:
            run(*compose, 'up', '-d', '--build', '--wait', '--wait-timeout', '120')
            cid = run(*compose, 'ps', '-q', 'review-api').strip()
            info = json.loads(run('docker', 'inspect', cid))[0]
            conf = info['HostConfig']
            if not (info['Config']['User'] == '10001:10001' and conf['ReadonlyRootfs']
                    and conf['NanoCpus'] == 2_000_000_000 and conf['Memory'] == 2**31
                    and conf['PidsLimit'] == 192 and 'ALL' in conf['CapDrop']
                    and 'noexec' in conf['Tmpfs']['/tmp']):
                raise RuntimeError('Unexpected resource limits or permissions')
            request('health')
            request('metrics', key, expected=401)
            request('reviews', monitor, expected=401)
            def review(source, expected):
                body = json.dumps({'files': [{'path': 'sample.py', 'content': source}]})
                return request('reviews', key, body, expected)
            review('x' * 1048577, 413)
            review('(' * 200 + '1' + ')' * 200, 413)
            result = review('# ' + marker + '\nprint(1)', 200)
            queued = review('# ' + marker + 'x' * 5000 + '\nprint(2)', 202)
            for _ in range(50):
                job = request('reviews/' + queued['id'], key)
                if job['status'] not in ('queued', 'running'):
                    break
                time.sleep(.5)
            if job['status'] != 'completed':
                raise RuntimeError('Async review failed')
            # A real outage in this disposable project must fail readiness without logging request data.
            run(*compose, 'stop', 'db')
            request('health', expected=503)
            run(*compose, 'up', '-d', '--wait', '--wait-timeout', '60', 'db')
            request('health')
            stats = request('metrics', monitor)
            if result['status'] != 'completed' or stats['reviewsLastHour']['failed'] < 1:
                raise RuntimeError('Review or failure accounting failed')
            logs = run(*compose, 'logs', '--no-color')
            sensitive = (marker, key, monitor, env['REVIEW_LLM_CLOUD_TOKEN'], env['REVIEW_QUEUE_KEY'],
                         env['REVIEW_DB_PASSWORD'])
            if any(value in logs or value in json.dumps(stats) for value in sensitive):
                raise RuntimeError('Sensitive value in logs or metrics')
            print('PASS: health, limits, authentication, large/deep inputs, async, DB recovery, metrics, log canaries')
        finally:
            run(*compose, 'down', '--volumes', '--rmi', 'local')


if __name__ == '__main__':
    main()
