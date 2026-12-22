package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.Language;
import io.github.kkami121.codeanalyzer.json.Json;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Build prompts from the head file only. Raw diff text and deleted lines never leave the service. */
final class ReviewHunks {
    record Hunk(String path, int start, int end, String data, int risk) {}
    private static final String MASK = "[REDACTED]";
    private static final Pattern KEY = Pattern.compile(
            "(?i)(?:password|passwd|pwd|secret|api[-_ ]?key|access[-_ ]?key|private[-_ ]?key|token|credential|authorization)"
            + "[\\w-]*[\"']?\\s*[:=]|bearer\\s+\\S+|AKIA[A-Z0-9]{16}|gh[pousr]_|github_pat_|xox[baprs]-"
            + "|AIza[\\w-]{30}|sk-[\\w-]{12}|eyJ[\\w-]+\\.eyJ|://[^/\\s:@]+:[^/\\s@]+@|-----BEGIN .*PRIVATE KEY");
    private static final Pattern RISK = Pattern.compile("(?i)auth|login|password|token|sql|select |execute|file|open\\(|path|upload");
    final List<Hunk> chunks = new ArrayList<>();
    int skipped;
    boolean masked;

    static boolean sensitive(String text) {
        return KEY.matcher(text).find();
    }

    ReviewHunks(ReviewInput input, Map<?, ?> secrets, List<Map<String,Object>> rules, LlmSettings settings) {
        for (var file : input.files()) {
            if (file.skipReason() != null) continue;
            if (file.patch() == null) { skipped++; continue; }
            String path = file.path();
            if (sensitive(path)) { masked = true; skipped++; continue; }
            String[] lines = file.content().split("\\r?\\n", -1);
            BitSet hidden = new BitSet();
            if (!(secrets.get(path) instanceof List<?> spans)) throw new IllegalArgumentException("Missing mask data");
            for (Object span : spans) {
                var pair = (List<?>) span;
                hidden.set(((Number) pair.get(0)).intValue() - 1, ((Number) pair.get(1)).intValue());
            }
            boolean pem = false;
            String multiline = null;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.contains("-----BEGIN") && line.contains("PRIVATE KEY")) pem = true;
                if (pem || multiline != null || hidden.get(i) || sensitive(line)) {
                    lines[i] = MASK;
                    masked = true;
                    if (multiline != null) {
                        if (line.contains(multiline)) multiline = null;
                    } else {
                        for (String quote : List.of("\"\"\"", "'''")) {
                            if (line.contains(quote) && line.indexOf(quote) == line.lastIndexOf(quote)) multiline = quote;
                        }
                    }
                }
                if (line.contains("-----END") && line.contains("PRIVATE KEY")) pem = false;
            }
            var fileRules = rules.stream().filter(r -> path.equals(r.get("path"))).toList();
            for (var range : file.patch().ranges(path).entrySet()) {
                int from = range.getKey();
                int to = range.getValue();
                if (chunks.size() >= 1024) { skipped++; continue; }
                while (from <= to) {
                    if (chunks.size() >= 1024) { skipped++; break; }
                    int end = Math.min(from + 127, to);
                    int context = settings.contextLines();
                    while (true) {
                        Hunk chunk = build(path, lines, from, end, context, fileRules);
                        int bytes = chunk.data().getBytes(StandardCharsets.UTF_8).length;
                        if (bytes <= settings.maxTokens() - 1600) {
                            chunks.add(chunk);
                            break;
                        }
                        if (context > 0) context /= 2;
                        else if (end > from) end = (end + from) / 2;
                        else { skipped++; break; }
                    }
                    from = end + 1;
                }
            }
        }
        chunks.sort(Comparator.comparingInt(Hunk::risk).reversed());
    }

    private static Hunk build(String path, String[] lines, int from, int to, int context,
                              List<Map<String,Object>> rules) {
        int first = Math.max(1, from - context);
        int last = Math.min(lines.length, to + context);
        var nearby = new ArrayList<Object>();
        int risk = 0;
        for (var rule : rules) {
            if (((Number) rule.get("line")).intValue() > last || ((Number) rule.get("endLine")).intValue() < first) continue;
            if ("SECURITY".equals(rule.get("category"))) risk = 2;
            nearby.add(Map.of("rule",rule.get("ruleId"), "line",rule.get("line"), "severity",rule.get("severity")));
        }
        StringBuilder source = new StringBuilder();
        for (int n = first; n <= last; n++) source.append(n).append(" | ").append(lines[n-1]).append('\n');
        if (risk == 0 && (RISK.matcher(path).find() || RISK.matcher(source).find())) risk = 1;
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("path",path);
        data.put("language",Language.fromFileName(path).name());
        data.put("changedStart",from);
        data.put("changedEnd",to);
        data.put("ruleFindings",nearby);
        data.put("source",source.toString());
        return new Hunk(path,from,to,Json.write(data),risk);
    }
}
