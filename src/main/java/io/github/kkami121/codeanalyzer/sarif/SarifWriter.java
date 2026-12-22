package io.github.kkami121.codeanalyzer.sarif;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.analysis.AnalysisReport;
import io.github.kkami121.codeanalyzer.analysis.Finding;
import io.github.kkami121.codeanalyzer.analysis.Rule;
import io.github.kkami121.codeanalyzer.analysis.Severity;
import io.github.kkami121.codeanalyzer.json.Json;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SARIF 2.1.0. Pass repository-relative SourceFile names for code scanning. */
public final class SarifWriter {
    private static final String SCHEMA =
            "https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json";

    private SarifWriter() {
    }

    public static String write(AnalysisReport report) {
        return write(Collections.singletonList(report));
    }

    public static String write(Iterable<AnalysisReport> reports) {
        List<Object> rules = new ArrayList<>();
        for (Rule rule : CodeAnalyzer.rules()) {
            Map<String, Object> descriptor = new LinkedHashMap<>();
            descriptor.put("id", rule.id());
            descriptor.put("shortDescription", text(rule.displayName()));
            descriptor.put("fullDescription", text(rule.description()));
            descriptor.put("defaultConfiguration", field("level", level(rule.defaultSeverity())));
            descriptor.put("help", text(rule.remediation() + "\nBefore: " + rule.badExample()
                    + "\nAfter: " + rule.goodExample()));
            List<String> tags = new ArrayList<>();
            tags.add(rule.category().name().toLowerCase(java.util.Locale.ROOT));
            if (rule.cwe() != null) {
                tags.add(rule.cwe());
            }
            descriptor.put("properties", field("tags", tags));
            rules.add(descriptor);
        }
        Map<String, Object> driver = new LinkedHashMap<>();
        driver.put("name", "Code Analyzer");
        driver.put("version", CodeAnalyzer.VERSION);
        driver.put("rules", rules);

        List<Object> results = new ArrayList<>();
        List<Object> files = new ArrayList<>();
        for (AnalysisReport report : reports) {
            String uri = uri(report.sourceName());
            Map<String, Object> file = new LinkedHashMap<>();
            file.put("uri", uri);
            file.put("rulesApplied", report.rulesApplied());
            file.put("errors", report.parseErrors().size() + report.metrics().lexErrorCount());
            files.add(file);
            for (Finding f : report.findings()) {
                results.add(result(uri, f));
            }
        }
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("tool", field("driver", driver));
        run.put("columnKind", "utf16CodeUnits");
        run.put("properties", field("analyzedFiles", files));
        run.put("results", results);
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("$schema", SCHEMA);
        log.put("version", "2.1.0");
        log.put("runs", Collections.singletonList(run));
        return Json.writePretty(log);
    }

    private static Map<String, Object> result(String uri, Finding finding) {
        Map<String, Object> region = new LinkedHashMap<>();
        region.put("startLine", finding.line());
        region.put("startColumn", finding.column());
        region.put("endLine", finding.endLine());
        region.put("endColumn", finding.endColumn() + 1);
        Map<String, Object> location = new LinkedHashMap<>();
        location.put("artifactLocation", field("uri", uri));
        location.put("region", region);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ruleId", finding.ruleId());
        result.put("level", level(finding.severity()));
        // A TODO message in the legacy report includes raw comment text.
        result.put("message", text(finding.ruleId().equals(Rule.TODO_COMMENT.id())
                ? Rule.TODO_COMMENT.description() : finding.message()));
        result.put("locations", Collections.singletonList(field("physicalLocation", location)));
        result.put("partialFingerprints", field("primaryLocationLineHash", finding.fingerprint()));
        result.put("properties", field("severity", finding.severity()));
        return result;
    }

    private static String uri(String name) {
        String path = SourceFile.normalizePath(name);
        if (path.matches("^[A-Za-z]:/.*")) {
            path = "/" + path;
        }
        try {
            return new URI(path.startsWith("/") ? "file" : null, null, path, null).toASCIIString();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid SARIF path", e);
        }
    }

    private static String level(Severity severity) {
        switch (severity) {
            case CRITICAL:
            case HIGH:
                return "error";
            case MEDIUM:
                return "warning";
            default:
                return "note";
        }
    }

    private static Map<String, Object> text(String message) {
        return field("text", message);
    }

    private static Map<String, Object> field(String name, Object value) {
        return Collections.singletonMap(name, value);
    }
}
