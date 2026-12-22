"""Small project-owned controls. Never combine their scores with public ground truth."""


def controls():
    block = ''.join(f'    x = (x + {n}) * 3\n' for n in range(19))
    plain = 'def f(x):\n    return x\n'
    pairs = {
        'empty-catch': ('try:\n    f()\nexcept ValueError:\n    pass',
                        'try:\n    f()\nexcept ValueError:\n    raise'),
        'broad-exception': ('try:\n    f()\nexcept BaseException:\n    log()',
                            'try:\n    f()\nexcept ValueError:\n    log()'),
        'long-function': ('def f(x):\n' + '    x += 1\n' * 82 + '    return x', plain),
        'high-complexity': ('def f(x):\n' + '    if x:\n        g()\n' * 17, plain),
        'deep-nesting': ('def f(x):\n' + ''.join('    ' * n + 'if x:\n' for n in range(1, 7))
                         + '    ' * 7 + 'return x', plain),
        'too-many-parameters': ('def f(a,b,c,d,e,f,g):\n    return a', plain),
        'mutable-default-argument': ('def f(x=[]):\n    return x', plain),
        'unused-import': ('import os\nprint(1)', 'import os\nprint(os.name)'),
        'unreachable-code': ('def f(x):\n    return x\n    log(x)', plain),
        'todo-comment': ('# TODO validate input\nprint(1)', '# validate input\nprint(1)'),
        'placeholder-implementation': ('def f(x):\n    pass', plain),
        'none-comparison': ('ok = x == None', 'ok = x is None'),
        'string-reference-comparison': ('return s == "ok";', 'return "ok".equals(s);'),
        'duplicate-code': ('def one(x):\n' + block + 'def two(y):\n' + block.replace('x', 'y'),
                           'def one(x):\n' + block[:block.index('    x = (x + 4)')]),
        'sql-injection': ('cursor.execute("SELECT * FROM t WHERE id=" + value)',
                          'cursor.execute("SELECT * FROM t WHERE id=?", (value,))'),
        'command-injection': ('import os\nos.system(command)', 'print(command)'),
        'code-injection': ('eval(value)', 'int(value)'),
        'hardcoded-secret': ('api_key = "demo-4d2K9x"', 'api_key = os.getenv("APP_KEY")'),
        'insecure-deserialization': ('import pickle\npickle.loads(value)', 'import json\njson.loads(value)'),
        'weak-hash': ('import hashlib\nhashlib.md5(data)', 'import hashlib\nhashlib.sha256(data)'),
        'weak-cipher': ('Cipher.getInstance("DES");', 'Cipher.getInstance("AES/GCM/NoPadding");'),
        'insecure-random': ('import random\ndef make_token():\n    return random.randint(0, 1000)',
                            'import secrets\ndef make_token():\n    return secrets.token_hex(32)'),
        'tls-verification-disabled': ('requests.get(url, verify=False)', 'requests.get(url, verify=True)'),
        'xml-external-entities': ('DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();',
                                  'DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();'
                                  ' f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);'),
        'debug-mode-enabled': ('app.run(debug=True)', 'app.run(debug=False)'),
        'insecure-temp-file': ('tempfile.mktemp()', 'tempfile.NamedTemporaryFile()'),
        'bind-all-interfaces': ('app.run(host="0.0.0.0")', 'app.run(host="127.0.0.1")'),
        'missing-timeout': ('requests.get(url)', 'requests.get(url, timeout=4)'),
        'stack-trace-exposure': ('ex.printStackTrace();', 'log.warn("failed");'),
    }
    for rule, pair in pairs.items():
        for index, text in enumerate(pair):
            ext = 'py'
            if rule in ('string-reference-comparison', 'weak-cipher',
                        'xml-external-entities', 'stack-trace-exposure'):
                ext = 'java'
                method = 'boolean f(String s)' if rule == 'string-reference-comparison' else 'void f()'
                text = 'class Example { ' + method + ' { ' + text + ' } }'
            yield ext, text + '\n', rule, index == 0
