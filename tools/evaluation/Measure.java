import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.analysis.AnalysisReport;
import io.github.kkami121.codeanalyzer.analysis.Finding;
import io.github.kkami121.codeanalyzer.analysis.Rule;
import io.github.kkami121.codeanalyzer.json.Json;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** One JVM for all examples. Receives only language + source, never labels or expected rule IDs. */
public final class Measure {
    public static void main(String[] args) throws Exception {
        Map<String, Object> rules = new LinkedHashMap<>();
        for (Rule rule : CodeAnalyzer.rules()) rules.put(rule.id(),rule.cwe());
        System.out.println(Json.write(rules));
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            Map<?, ?> input = (Map<?, ?>) Json.parse(line);
            AnalysisReport report = CodeAnalyzer.analyze(new SourceFile(
                    "unit." + input.get("ext"), (String) input.get("code")));
            if (!report.rulesApplied()) throw new IllegalStateException("Rule evaluation disabled");
            Map<String,Integer> counts = new LinkedHashMap<>();
            for (Finding item : report.findings()) counts.merge(item.ruleId(),1,Integer::sum);
            System.out.println(Json.write(Map.of("hits",counts,
                    "errors",report.parseErrors().size() + report.metrics().lexErrorCount())));
        }
    }
}
