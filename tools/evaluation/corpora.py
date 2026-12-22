"""Pinned public inputs. Read only selected text entries, never extract or execute an archive."""
import csv
import hashlib
import io
import json
from pathlib import Path
import re
import shutil
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CACHE = ROOT / 'data/evaluation'
SOURCES = json.loads((HERE / 'sources.json').read_text(encoding='utf-8'))

# Only match the task's actual label. Other alerts in that file have no ground truth.
CWE = {78: 'command-injection', 89: 'sql-injection', 209: 'stack-trace-exposure',
       327: 'weak-cipher', 328: 'weak-hash', 330: 'insecure-random',
       390: 'empty-catch', 396: 'broad-exception', 502: 'insecure-deserialization',
       597: 'string-reference-comparison', 611: 'xml-external-entities'}


def verify(path, expected):
    with path.open('rb') as handle:
        if hashlib.file_digest(handle, 'sha256').hexdigest() != expected:
            raise ValueError(f'{path.name} checksum mismatch; verify source before replacing')


def archive(name):
    info = SOURCES[name]
    CACHE.mkdir(exist_ok=True, parents=True)
    path = CACHE / (name + '.zip')
    if not path.exists():
        url = 'https://codeload.github.com/{repo}/zip/{revision}'.format(**info)
        tmp = path.with_suffix('.part')
        print(f'Downloading {name}...', flush=True)
        with urllib.request.urlopen(url, timeout=180) as response, tmp.open('wb') as handle:
            shutil.copyfileobj(response, handle)
        verify(tmp, info['sha256'])
        tmp.replace(path)
    else:
        verify(path, info['sha256'])
    return zipfile.ZipFile(path)


def owasp(name, data):
    ext = 'java' if name == 'java' else 'py'
    names = {Path(p).stem: p for p in data.namelist()
             if '/testcode/BenchmarkTest' in p and p.endswith('.' + ext)}
    labels, = [p for p in data.namelist() if p.count('/') == 1 and '/expectedresults-' in p
               and p.endswith('.csv')]
    rows = csv.reader(io.StringIO(data.read(labels).decode('utf-8-sig')), skipinitialspace=True)
    next(rows)
    seen = set()
    for test, _, label, cwe in rows:
        if test in seen or test not in names or label not in ('true', 'false'):
            raise ValueError(f'Inconsistent OWASP label: {test}')
        seen.add(test)
        if int(cwe) in CWE:
            yield ext, data.read(names[test]).decode(), CWE[int(cwe)], label == 'true'
    if seen != names.keys():
        raise ValueError('Mismatched OWASP inventory')


# Variant 01 has a fixed template. Isolate bad and the concrete good methods;
# the public good() dispatcher does not implement the case.
METHOD = re.compile(r'^    (?:public|private) (?:static )?void (bad|good\w+)\([^\n]*\n'
                    r'    \{\n.*?^    \}[ \t]*$', re.M | re.S)


def juliet(data):
    for path in sorted(data.namelist()):
        match = re.search(r'/juliet-cwe(\d+)/.+_01\.java$', path)
        if not match or int(match[1]) not in CWE:
            continue
        rule = CWE[int(match[1])]
        code = data.read(path).decode().replace('\r\n', '\n')
        methods = list(METHOD.finditer(code))
        if sum(m[1] == 'bad' for m in methods) != 1 or len(methods) < 2:
            raise ValueError('Unrecognized Juliet template: ' + path)
        for m in methods:
            yield 'java', 'class Unit {\n' + m[0] + '\n}\n', rule, m[1] == 'bad'


def library(name, data):
    prefix, suffix, ext = ('src/', '.java', 'java') if name == 'jdk' else ('Lib/', '.py', 'py')
    for path in sorted(data.namelist()):
        rel = path.partition('/')[2]
        if rel.startswith(prefix) and rel.endswith(suffix):
            yield ext, data.read(path).decode('utf-8', 'replace'), None, None


def samples(name):
    with archive(name) as data:
        if name in ('java', 'python'):
            yield from owasp(name, data)
        elif name == 'juliet':
            yield from juliet(data)
        else:
            yield from library(name, data)
