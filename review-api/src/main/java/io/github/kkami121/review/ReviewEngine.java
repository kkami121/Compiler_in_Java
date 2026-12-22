package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.analysis.*;
import io.github.kkami121.codeanalyzer.json.Json;
import io.github.kkami121.codeanalyzer.sarif.SarifWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Single-use worker. No database, HTTP clients or user-controlled command arguments. */
public final class ReviewEngine {
    static final int DEPTH_EXIT = 42;
    private static final int MAX_DEPTH = 128;

    public static void main(String[] args) throws IOException {
        ReviewInput input = ReviewInput.parse(System.in.readAllBytes(), Integer.MAX_VALUE, Integer.MAX_VALUE);
        for (var file : input.files()) {
            if (file.skipReason() == null && tooDeep(new SourceFile(file.path(), file.content()))) {
                System.exit(DEPTH_EXIT);
            }
        }
        System.out.write(Json.write(analyze(input)).getBytes(StandardCharsets.UTF_8));
    }

    // Run even the preflight lexer inside the time- and heap-limited process.
    static boolean tooDeep(SourceFile file) {
        int brackets = 0, indent = 0;
        for (var token : CodeAnalyzer.tokenize(file.content(), file.language()).tokens()) {
            switch (token.kind()) {
                case INDENT -> indent++;
                case DEDENT -> indent = Math.max(0, indent - 1);
                case OPERATOR -> {
                    switch (token.text()) {
                        case "(", "[", "{" -> brackets++;
                        case ")", "]", "}" -> brackets = Math.max(0, brackets - 1);
                    }
                }
                default -> { }
            }
            if (brackets + indent > MAX_DEPTH) return true;
        }
        return false;
    }

    static Map<String, Object> analyze(ReviewInput input) {
        List<AnalysisReport> reports = new ArrayList<>();
        List<Object> files = new ArrayList<>();
        List<Object> findings = new ArrayList<>();
        Map<String, List<List<Integer>>> secretLines = new HashMap<>();
        EnumMap<Severity, Integer> counts = new EnumMap<>(Severity.class);
        for (Severity level : Severity.values()) counts.put(level, 0);
        boolean complete = true;
        boolean passed = true;
        for (ReviewInput.File file : input.files()) {
            String path = file.path();
            if (file.skipReason() != null) {
                files.add(Map.of("path", path, "rulesApplied", false, "reason", file.skipReason()));
                if (!file.skipReason().equals("excluded")) complete = false;
                continue;
            }
            AnalysisReport full = CodeAnalyzer.analyze(new SourceFile(path, file.content()));
            if (!input.llm().equals("off")) {
                // Collect secret locations before the caller's exclusions, overrides and changed-line filter.
                secretLines.put(path, full.findings().stream()
                        .filter(f -> Rule.HARDCODED_SECRET.id().equals(f.ruleId()))
                        .map(f -> List.of(f.line(), f.endLine())).toList());
            }
            AnalysisReport report = full.filter(input.config(), input.changed() ? file.patch() : null);
            reports.add(report);
            int errors = report.parseErrors().size() + report.metrics().lexErrorCount();
            files.add(Map.of("path", path, "rulesApplied", report.rulesApplied(), "errors", errors));
            if (errors != 0) complete = false;
            for (Finding f : report.findings()) {
                counts.merge(f.severity(), 1, Integer::sum);
                if (f.severity().compareTo(input.threshold()) >= 0) passed = false;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("source", "rule");
                row.put("ruleId", f.ruleId());
                row.put("category", f.category());
                row.put("severity", f.severity());
                row.put("cwe", f.cwe());
                row.put("path", path);
                row.put("line", f.line());
                row.put("column", f.column());
                row.put("endLine", f.endLine());
                row.put("endColumn", f.endColumn());
                // Legacy messages can quote comments or identifiers. Persist only catalog text.
                row.put("message", Rule.fromId(f.ruleId()).description());
                row.put("remediation", f.remediation());
                row.put("fingerprint", f.fingerprint());
                findings.add(row);
            }
        }
        Map<String, Object> summary = Map.of("severityCounts", counts, "analyzedFiles", reports.size(),
                "complete", complete && !reports.isEmpty(), "passed", passed && !reports.isEmpty(),
                "failOn", input.threshold());
        return Map.of("result", Map.of("summary", summary, "files", files, "findings", findings),
                "sarif", safeSarif(reports), "secretLines", secretLines);
    }

    private static Object safeSarif(List<AnalysisReport> reports) {
        Map<?, ?> sarif = (Map<?, ?>) Json.parse(SarifWriter.write(reports));
        Map<?, ?> run = (Map<?, ?>) ((List<?>) sarif.get("runs")).get(0);
        for (Object item : (List<?>) run.get("results")) {
            Map<?, ?> result = (Map<?, ?>) item;
            Rule rule = Rule.fromId((String) result.get("ruleId"));
            @SuppressWarnings("unchecked")
            Map<String, Object> message = (Map<String, Object>) result.get("message");
            message.put("text", rule.description());
        }
        return sarif;
    }
}
