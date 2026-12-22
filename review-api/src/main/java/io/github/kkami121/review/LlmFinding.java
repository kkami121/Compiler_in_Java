package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.analysis.Severity;
import io.github.kkami121.codeanalyzer.json.Json;

import java.util.*;

record LlmFinding(String path, int line, int endLine, String category, Severity severity,
                  String cwe, String message, String suggestion, double confidence) {
    private static final Set<String> FIELDS = Set.of("path","line","endLine","category","severity",
            "cwe","message","suggestion","confidence");

    static List<LlmFinding> parse(String json) {
        if (json == null || !(Json.parse(json) instanceof Map<?,?> obj) || obj.size() != 1
                || !(obj.get("findings") instanceof List<?> rows) || rows.size() > 20) {
            throw new IllegalArgumentException();
        }
        List<LlmFinding> result = new ArrayList<>();
        for (Object item : rows) {
            if (!(item instanceof Map<?,?> row) || !FIELDS.containsAll(row.keySet())
                    || !(row.get("line") instanceof Long line) || !(row.get("endLine") instanceof Long end)
                    || line < 1 || end < line || end > Integer.MAX_VALUE
                    || !(row.get("confidence") instanceof Number score) || !Double.isFinite(score.doubleValue())
                    || score.doubleValue() < 0 || score.doubleValue() > 1) throw new IllegalArgumentException();
            String path = text(row, "path", false);
            String category = text(row, "category", false);
            String severity = text(row, "severity", false);
            String cwe = text(row, "cwe", true);
            if (!Set.of("bug","security","performance","maintainability").contains(category)
                    || !Set.of("low","medium","high").contains(severity)
                    || (cwe != null && !cwe.matches("CWE-[0-9]{1,6}"))) throw new IllegalArgumentException();
            result.add(new LlmFinding(path, line.intValue(), end.intValue(), category,
                    Severity.valueOf(severity.toUpperCase(Locale.ROOT)), cwe, text(row,"message",false),
                    text(row,"suggestion",true), score.doubleValue()));
        }
        return result;
    }

    private static String text(Map<?,?> row, String key, boolean optional) {
        Object value = row.get(key);
        if (value == null && optional) return null;
        if (!(value instanceof String text) || text.isBlank() || text.length() > 2048
                || text.indexOf('\0') >= 0 || ReviewHunks.sensitive(text)) throw new IllegalArgumentException();
        return text;
    }

    boolean within(ReviewHunks.Hunk hunk, double threshold) {
        return path.equals(hunk.path()) && line >= hunk.start() && endLine <= hunk.end() && confidence >= threshold;
    }

    boolean duplicates(Map<String,Object> other) {
        if (!path.equals(other.get("path")) || line > ((Number) other.get("endLine")).intValue()
                || endLine < ((Number) other.get("line")).intValue()) return false;
        String normalized = message.trim().toLowerCase(Locale.ROOT);
        return (cwe != null && cwe.equals(other.get("cwe")))
                || normalized.equals(other.get("message").toString().trim().toLowerCase(Locale.ROOT))
                || normalized.replace(' ', '-').contains(other.get("ruleId").toString());
    }

    Map<String,Object> asMap(String hunkHash) {
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("source","llm");
        row.put("ruleId","llm-" + category);
        row.put("path",path);
        row.put("line",line);
        row.put("endLine",endLine);
        row.put("column",null);
        row.put("endColumn",null);
        row.put("severity",severity.name());
        row.put("category",category);
        row.put("cwe",cwe);
        row.put("message",message);
        row.put("remediation",suggestion);
        row.put("confidence",confidence);
        row.put("fingerprint",LlmPrompt.hash(hunkHash + "\0" + line + "\0" + category + "\0" + message));
        return row;
    }
}
