package io.github.kkami121.codeanalyzer.analysis;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static io.github.kkami121.codeanalyzer.analysis.Category.*;
import static io.github.kkami121.codeanalyzer.analysis.Severity.*;

/** Stable rule IDs and guidance. Actual severity may depend on the evidence. */
public enum Rule {
    EMPTY_CATCH("Empty catch", QUALITY, LOW, "CWE-390",
            "An exception is silently discarded.", "Handle the failure or propagate it with context.",
            "except ValueError: pass", "except ValueError as e: raise InputError() from e"),
    BROAD_EXCEPTION("Broad exception", QUALITY, MEDIUM, "CWE-396",
            "The handler catches unrelated failures.", "Catch the expected exception type.",
            "except: recover()", "except OSError: recover()"),
    LONG_FUNCTION("Long function", QUALITY, LOW, null,
            "A function exceeds the line limit.", "Extract a named operation with clear inputs.",
            "def save(x): ... # 100 lines", "def save(x): store(validate(x))"),
    HIGH_COMPLEXITY("High complexity", QUALITY, MEDIUM, null,
            "A function has too many decision paths.", "Split independent decisions into tested helpers.",
            "if a and b or c and d: run()", "if eligible(user): run()"),
    DEEP_NESTING("Deep nesting", QUALITY, MEDIUM, null,
            "Nested blocks make the main path hard to follow.", "Return early for invalid inputs.",
            "if valid:\n    if ready: run()", "if not valid: return\nif ready: run()"),
    TOO_MANY_PARAMETERS("Too many parameters", QUALITY, LOW, null,
            "A function takes many separate arguments.", "Group related values in a parameter object.",
            "def ship(a,b,c,d,e,f,g): ...", "def ship(order, address): ..."),
    MUTABLE_DEFAULT_ARGUMENT("Mutable default argument", QUALITY, MEDIUM, null,
            "Calls share a mutable default.", "Create a new collection inside the function.",
            "def f(xs=[]): return xs", "def f(xs=None): return [] if xs is None else xs"),
    UNUSED_IMPORT("Unused import", QUALITY, LOW, null,
            "An imported name is unused.", "Remove the import after checking for side effects.",
            "import os\nprint(1)", "print(1)"),
    UNREACHABLE_CODE("Unreachable code", QUALITY, MEDIUM, "CWE-561",
            "A statement follows an unconditional exit.", "Move required work before the exit.",
            "return x\nlog()", "log()\nreturn x"),
    TODO_COMMENT("Unresolved task", QUALITY, INFO, null,
            "A comment marks pending work.", "Complete the work or track it in an issue.",
            "# TODO validate", "validate(request)"),
    PLACEHOLDER_IMPLEMENTATION("Placeholder implementation", QUALITY, LOW, null,
            "A function has an empty or placeholder body.", "Implement the contract and test its result.",
            "def total(xs): pass", "def total(xs): return sum(xs)"),
    NONE_COMPARISON("None comparison", QUALITY, LOW, null,
            "Equality can call user-defined comparison code.", "Use identity comparison for None.",
            "x == None", "x is None"),
    STRING_REFERENCE_COMPARISON("String reference comparison", QUALITY, MEDIUM, "CWE-597",
            "Java string references are compared by identity.", "Use null-safe value equality.",
            "s == \"ok\"", "\"ok\".equals(s)"),
    DUPLICATE_CODE("Duplicate code", QUALITY, LOW, null,
            "Two code fragments repeat the same logic.", "Extract shared behavior and test both callers.",
            "x = a*b + fee\ny = c*d + fee", "x = cost(a,b)\ny = cost(c,d)"),

    SQL_INJECTION("SQL injection", SECURITY, HIGH, "CWE-89",
            "A query is built from dynamic text.", "Bind values with driver parameters. Allowlist identifiers.",
            "cur.execute('SELECT * FROM t WHERE id=' + x)", "cur.execute('SELECT * FROM t WHERE id=?', (x,))"),
    COMMAND_INJECTION("Command injection", SECURITY, HIGH, "CWE-78",
            "A command may include untrusted input.", "Use a fixed executable and validated arguments without a shell.",
            "os.system('echo ' + x)", "subprocess.run(['echo', x], check=True)"),
    CODE_INJECTION("Dynamic code execution", SECURITY, HIGH, "CWE-95",
            "Dynamic evaluation can execute input as code.", "Parse data using a constrained format.",
            "eval(data)", "json.loads(data)"),
    HARDCODED_SECRET("Hardcoded secret", SECURITY, HIGH, "CWE-798",
            "A literal resembles a credential.", "Revoke exposed credentials and inject replacements at runtime.",
            "password = 'example-only'", "password = os.environ['DB_PASSWORD']"),
    INSECURE_DESERIALIZATION("Unsafe deserialization", SECURITY, HIGH, "CWE-502",
            "Object deserialization can invoke unexpected code.", "Use a data-only format and validate its structure.",
            "pickle.loads(data)", "validate(json.loads(data))"),
    WEAK_HASH("Weak hash", SECURITY, MEDIUM, "CWE-328",
            "An outdated digest is used.", "Use SHA-256 for file digests and a password-specific KDF for passwords.",
            "hashlib.md5(data)", "hashlib.sha256(data)"),
    WEAK_CIPHER("Weak cipher", SECURITY, MEDIUM, "CWE-327",
            "A weak cipher or mode is selected.", "Use authenticated encryption with a unique nonce per key.",
            "Cipher.getInstance(\"DES\")", "Cipher.getInstance(\"AES/GCM/NoPadding\")"),
    INSECURE_RANDOM("Predictable random value", SECURITY, MEDIUM, "CWE-330",
            "A security token uses a general purpose random generator.", "Use a cryptographically secure token generator.",
            "token = random.random()", "token = secrets.token_urlsafe(32)"),
    TLS_VERIFICATION_DISABLED("TLS verification disabled", SECURITY, HIGH, "CWE-295",
            "Certificate or hostname validation is bypassed.", "Verify the server with a trusted CA.",
            "requests.get(url, verify=False)", "requests.get(url, verify=True, timeout=5)"),
    XML_EXTERNAL_ENTITIES("XML external entities", SECURITY, MEDIUM, "CWE-611",
            "An XML parser may resolve external entities.", "Reject DTDs and disable external entity resolution.",
            "factory = DocumentBuilderFactory.newInstance()", "factory.setFeature(\"http://apache.org/xml/features/disallow-doctype-decl\", true)"),
    DEBUG_MODE_ENABLED("Debug mode enabled", SECURITY, MEDIUM, "CWE-489",
            "Debugging may expose application internals.", "Disable debugging in deployed environments.",
            "app.run(debug=True)", "app.run(debug=False)"),
    INSECURE_TEMP_FILE("Unsafe temporary file", SECURITY, MEDIUM, "CWE-377",
            "A temporary path is chosen before the file is created.", "Create and open a unique temporary file atomically.",
            "tempfile.mktemp()", "tempfile.NamedTemporaryFile()"),
    BIND_ALL_INTERFACES("All network interfaces", SECURITY, LOW, "CWE-1327",
            "A service listens on every interface.", "Bind to loopback when only local clients need access.",
            "app.run(host='0.0.0.0')", "app.run(host='127.0.0.1')"),
    MISSING_TIMEOUT("Missing timeout", SECURITY, LOW, "CWE-400",
            "A network request lacks a timeout.", "Set bounded connect and read timeouts.",
            "requests.get(url)", "requests.get(url, timeout=(3, 10))"),
    STACK_TRACE_EXPOSURE("Stack trace exposure", SECURITY, LOW, "CWE-209",
            "An exception trace may reveal internal details.", "Return a generic error and log a safe event ID.",
            "e.printStackTrace()", "logger.warn(\"Request failed: {}\", eventId)");

    private final String id;
    private final String displayName;
    private final Category category;
    private final Severity defaultSeverity;
    private final String cwe;
    private final String description;
    private final String remediation;
    private final String badExample;
    private final String goodExample;

    private static final Map<String, Rule> BY_ID = new HashMap<>();
    static {
        for (Rule rule : values()) {
            BY_ID.put(rule.id, rule);
        }
    }

    Rule(String displayName, Category category, Severity severity, String cwe, String description,
         String remediation, String badExample, String goodExample) {
        this.id = name().toLowerCase(Locale.ROOT).replace('_', '-');
        this.displayName = displayName;
        this.category = category;
        this.defaultSeverity = severity;
        this.cwe = cwe;
        this.description = description;
        this.remediation = remediation;
        this.badExample = badExample;
        this.goodExample = goodExample;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public Category category() { return category; }
    public Severity defaultSeverity() { return defaultSeverity; }
    public String cwe() { return cwe; }
    public String description() { return description; }
    public String remediation() { return remediation; }
    public String badExample() { return badExample; }
    public String goodExample() { return goodExample; }

    public static Rule fromId(String id) {
        Rule rule = BY_ID.get(id);
        if (rule == null) {
            throw new IllegalArgumentException("Unknown rule: " + id);
        }
        return rule;
    }
}
