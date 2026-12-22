package io.github.kkami121.codeanalyzer.analysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 규칙 하나가 찾은 문제 하나. */
public final class Finding {

    private final String ruleId;
    private final Category category;
    private final Severity severity;
    private final String cwe;
    private final String message;
    private final int line;
    private final int column;
    private final int endLine;
    private final int endColumn;
    private final String fingerprint;

    Finding(String ruleId, Category category, Severity severity, String cwe, String message,
            int line, int column, int endLine) {
        this(ruleId, category, severity, cwe, message, line, column, endLine, column, null);
    }

    Finding(String ruleId, Category category, Severity severity, String cwe, String message,
            int line, int column, int endLine, int endColumn, String fingerprint) {
        this.ruleId = ruleId;
        this.category = category;
        this.severity = severity;
        this.cwe = cwe;
        this.message = message;
        this.line = line;
        this.column = column;
        this.endLine = endLine;
        this.endColumn = endColumn;
        this.fingerprint = fingerprint;
    }

    static String fingerprint(String id, String path, String normalizedLine) {
        try {
            String key = id + '\0' + path + '\0' + normalizedLine;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    Finding withSeverity(Severity value) {
        return value == severity ? this : new Finding(ruleId, category, value, cwe, message,
                line, column, endLine, endColumn, fingerprint);
    }

    /** 규칙 이름. 예: {@code sql-injection}. */
    public String ruleId() {
        return ruleId;
    }

    public Category category() {
        return category;
    }

    public Severity severity() {
        return severity;
    }

    /** 대응하는 CWE (예: {@code CWE-89}). 없으면 null. */
    public String cwe() {
        return cwe;
    }

    public String message() {
        return message;
    }

    public int line() {
        return line;
    }

    public int column() {
        return column;
    }

    public int endLine() {
        return endLine;
    }

    /** 1부터 세며 마지막 문자를 포함한다. */
    public int endColumn() { return endColumn; }

    public String fingerprint() { return fingerprint; }

    public String remediation() { return Rule.fromId(ruleId).remediation(); }

    @Override
    public String toString() {
        return line + ":" + column + " " + severity + " " + ruleId + (cwe == null ? "" : " (" + cwe + ")") + " " + message;
    }
}
