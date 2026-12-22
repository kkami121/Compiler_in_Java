package io.github.kkami121.codeanalyzer.analysis;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ReviewTest {
    private static AnalysisReport analyze(String name, String text) {
        return CodeAnalyzer.analyze(new SourceFile(name, text));
    }

    @Test
    void allRulesHaveGuidanceAndUniqueIds() {
        Set<String> ids = new HashSet<>();
        int security = 0;
        for (Rule rule : CodeAnalyzer.rules()) {
            assertTrue(ids.add(rule.id()));
            assertSame(rule, Rule.fromId(rule.id()));
            assertFalse(rule.displayName().isEmpty());
            assertFalse(rule.description().isEmpty());
            assertFalse(rule.remediation().isEmpty());
            assertFalse(rule.badExample().isEmpty());
            assertFalse(rule.goodExample().isEmpty());
            assertNotEquals(rule.badExample(), rule.goodExample());
            assertNotNull(rule.defaultSeverity());
            if (rule.category() == Category.SECURITY) {
                security++;
                assertTrue(rule.cwe().matches("CWE-[0-9]+"));
            }
        }
        assertEquals(15, security);
        assertEquals(29, ids.size());
    }

    @Test
    void fingerprintIgnoresLineShiftsAndRepeatedWhitespaceButIncludesPathAndRule() {
        Finding a = analyze("src\\app.py", "eval( data )\n").findings().get(0);
        Finding b = analyze("./src/app.py", "\r\n\r\neval(  \tdata   )  \r\n").findings().get(0);
        assertEquals(3, b.line());
        assertTrue(a.fingerprint().matches("[a-f0-9]{64}"));
        assertEquals(a.fingerprint(), b.fingerprint());
        assertNotEquals(a.fingerprint(), analyze("other.py", "eval( data )").findings().get(0).fingerprint());
        assertNotEquals(a.fingerprint(), analyze("src/app.py", "eval( x )").findings().get(0).fingerprint());
        List<Finding> sameLine = analyze("a.py", "eval(x) # TODO check").findings();
        assertEquals(2, sameLine.size());
        assertNotEquals(sameLine.get(0).fingerprint(), sameLine.get(1).fingerprint());
    }

    @Test
    void repeatedStatementsRemainDistinctAndJsonRetainsOldKeys() {
        AnalysisReport report = analyze("a.py", "eval(x)\neval(x)\n");
        assertEquals(2, report.findings().size());
        Finding first = report.findings().get(0);
        assertEquals(first.fingerprint(), report.findings().get(1).fingerprint());
        assertEquals(7, first.endColumn());
        Map<?, ?> item = (Map<?, ?>) ((List<?>) JsonMapper.toMap(report).get("findings")).get(0);
        assertEquals("code-injection", item.get("rule"));
        assertEquals(1, item.get("endLine"));
        assertEquals(7, item.get("endColumn"));
        assertEquals(first.fingerprint(), item.get("fingerprint"));
        assertEquals(Rule.CODE_INJECTION.remediation(), item.get("remediation"));
    }

    @Test
    void filterIntersectsMultilineFindingsWithoutDiscardingFileContext() {
        AnalysisReport full = analyze("a.py", "eval(old)\neval(\n    data\n)\n# TODO cleanup\n");
        DiffParser diff = DiffParser.parse("--- a/a.py\n+++ b/a.py\n@@ -2,3 +2,3 @@\n eval(\n-    old\n+    data\n )\n");
        AnalysisReport changed = full.filter(AnalysisConfig.DEFAULT, diff);
        assertEquals(3, full.findings().size());
        assertEquals(1, changed.findings().size());
        assertSame(full.metrics(), changed.metrics());
        assertEquals(2, changed.findings().get(0).line());
        assertEquals(4, changed.findings().get(0).endLine());
        assertEquals(1, changed.findings().get(0).endColumn());
        assertFalse(analyze("a.tsx", "const App = () => <a/>").filter(AnalysisConfig.DEFAULT, diff).rulesApplied());
    }

    @Test
    void gitHeadersRenamesMultipleHunksAndDeletionOnly() {
        DiffParser diff = DiffParser.parse("diff --git a/old.py b/new file.py\nsimilarity index 70%\n"
                + "rename from old.py\nrename to new file.py\n--- a/old.py\n+++ b/new file.py\t\n"
                + "@@ -1 +1,2 @@ title\n-old\n+one\n+two\n@@ -5,0 +7 @@\n+three\n\\ No newline at end of file\n"
                + "diff --git a/gone.py b/gone.py\n--- a/gone.py\n+++ /dev/null\n@@ -1 +0,0 @@\n-old\n"
                + "diff --git a/z.py b/z.py\n--- /dev/null\n+++ b/z.py\n@@ -0,0 +1 @@\n+++ content\n");
        assertEquals(2, diff.paths().size());
        assertEquals(2, diff.ranges("new file.py").size());
        assertEquals(2, diff.ranges("new file.py").get(1));
        assertTrue(diff.overlaps("new file.py", 7, 8));
        assertFalse(diff.overlaps("new file.py", 3, 6));
        assertTrue(diff.overlaps("z.py", 1, 1));
        assertFalse(diff.overlaps("gone.py", 1, 100));
        assertFalse(diff.overlaps("old.py", 1, 100));
    }

    @Test
    void quotedUtf8PathAndCrLf() {
        DiffParser diff = DiffParser.parse("--- /dev/null\r\n+++ \"b/src/\\355\\225\\234.py\"\r\n"
                + "@@ -0,0 +1 @@\r\n+eval(x)\r\n");
        assertTrue(diff.overlaps("src\\한.py", 1, 1));
    }

    @Test
    void malformedPatchesAreNotFullReviews() {
        assertTrue(DiffParser.parse("").paths().isEmpty());
        for (String patch : new String[] {"@@ -1 +1 @@\n-a\n+b\n", "--- a/a.py\n", "diff --git a/a.py b/a.py\n",
                "--- a/a.py\n+++ b/a.py\n@@ -1 +1,2 @@\n-a\n+b\n",
                "--- a/a.py\n+++ b/../a.py\n@@ -1 +1 @@\n-a\n+b\n",
                "--- a/a.py\n+++ b/a.py\n", "--- a/a.py\n+++ b/a.py\n@@ bad hunk\n"}) {
            assertThrows(IllegalArgumentException.class, () -> DiffParser.parse(patch));
        }
    }

    @Test
    void functionMetricsPointToTheLastToken() {
        StringBuilder source = new StringBuilder("def run(x):\n");
        for (int i = 0; i < 81; i++) {
            source.append("    x += 1\n");
        }
        source.append("    return x\n");
        Finding function = analyze("a.py", source.toString()).findings().stream()
                .filter(f -> f.ruleId().equals("long-function")).findFirst().get();
        assertEquals(83, function.endLine());
        assertEquals(12, function.endColumn());
    }

    @Test
    void policyFiltersAndRecomputesSeverity() {
        AnalysisConfig config = AnalysisConfig.parse("{\"exclude\":[\"**/gen/**\",\"*.spec.py\"],"
                + "\"rules\":{\"todo-comment\":false,\"code-injection\":\"critical\",\"unused-import\":true},"
                + "\"failOn\":\"high\"}");
        assertTrue(config.excludes("gen/a.py"));
        assertTrue(config.excludes("src\\gen\\b.py"));
        assertTrue(config.excludes("x.spec.py"));
        assertFalse(config.excludes("a.py"));
        assertEquals(Severity.HIGH, config.failOn());
        AnalysisReport report = analyze("a.py", "eval(x)\n# TODO cleanup\n").filter(config, null);
        assertEquals(1, report.findings().size());
        assertEquals(Severity.CRITICAL, report.highestSeverity());
        assertEquals(1, report.severityCounts().get(Severity.CRITICAL));
        assertNull(analyze("gen/a.py", "eval(x)").filter(config, null).highestSeverity());
    }

    @Test
    void invalidPolicyFailsClearly() {
        for (String json : new String[] {"[]", "{\"failOn\":\"urgent\"}", "{\"rules\":{\"unknown\":false}}",
                "{\"exclude\":true}", "{\"rules\":{\"todo-comment\":null}}", "{\"excludes\":[]}"}) {
            assertThrows(IllegalArgumentException.class, () -> AnalysisConfig.parse(json));
        }
    }
}
