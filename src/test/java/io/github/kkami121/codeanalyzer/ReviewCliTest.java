package io.github.kkami121.codeanalyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.kkami121.codeanalyzer.analysis.AnalysisReport;
import io.github.kkami121.codeanalyzer.sarif.SarifWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ReviewCliTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode run(int exit, String... args) throws IOException {
        PrintStream previous = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream output = new PrintStream(bytes, true, "UTF-8")) {
            System.setOut(output);
            assertEquals(exit, Main.run(args));
        } finally {
            System.setOut(previous);
        }
        return mapper.readTree(bytes.toByteArray());
    }

    @Test
    void sarifDistinguishesIncompleteFilesFromCleanFiles() throws IOException {
        JsonNode files = mapper.readTree(SarifWriter.write(Arrays.asList(
                CodeAnalyzer.analyze(new SourceFile("bad.py", "def broken(:\n")),
                CodeAnalyzer.analyze(new SourceFile("clean.py", "print(1)\n")),
                CodeAnalyzer.analyze(new SourceFile("other.ts", "let x = 1;")))))
                .at("/runs/0/properties/analyzedFiles");
        assertTrue(files.get(0).path("errors").asInt() > 0);
        assertEquals(0, files.get(1).path("errors").asInt());
        assertTrue(files.get(1).path("rulesApplied").asBoolean());
        assertFalse(files.get(2).path("rulesApplied").asBoolean());
    }

    @Test
    void catalogCli() throws IOException {
        JsonNode rules = run(0, "rules", "--format", "json");
        assertEquals(29, rules.size());
        for (JsonNode rule : rules) {
            for (String key : Arrays.asList("id", "name", "category", "defaultSeverity", "description",
                    "remediation", "badExample", "goodExample")) {
                assertFalse(rule.path(key).asText().isEmpty(), key);
            }
            assertTrue(rule.has("cwe"));
        }
    }

    @Test
    void sarifConformsToOasisSchemaAndCodeScanningFields() throws IOException {
        AnalysisReport python = CodeAnalyzer.analyze(new SourceFile("src/한 #1.py",
                "eval(x)\n# TODO private-comment\npassword = 'zZ9!xQ'\n"));
        AnalysisReport java = CodeAnalyzer.analyze(new SourceFile("Example.java",
                "class Example { void test() { String password = \"zZ9!xQ\"; } }"));
        String json = SarifWriter.write(Arrays.asList(python, java));
        assertFalse(json.contains("private-comment"));
        assertFalse(json.contains("zZ9!xQ"));
        JsonNode log = mapper.readTree(json);
        try (InputStream schema = getClass().getResourceAsStream("/sarif-schema-2.1.0.json")) {
            assertNotNull(schema);
            JsonSchema validator = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V4).getSchema(schema);
            assertTrue(validator.validate(log).isEmpty(), () -> validator.validate(log).toString());
            assertFalse(validator.validate(mapper.readTree("{}")).isEmpty());
        }
        assertEquals("2.1.0", log.path("version").asText());
        JsonNode run = log.at("/runs/0");
        assertEquals(29, run.at("/tool/driver/rules").size());
        assertEquals("utf16CodeUnits", run.path("columnKind").asText());
        JsonNode results = run.path("results");
        assertEquals(4, results.size());
        assertEquals("warning", results.at("/0/level").asText());
        assertEquals("note", results.at("/1/level").asText());
        assertEquals("error", results.at("/2/level").asText());
        assertEquals("Example.java", results.at("/3/locations/0/physicalLocation/artifactLocation/uri").asText());
        assertEquals("code-injection", results.at("/0/ruleId").asText());
        assertEquals(python.findings().get(0).fingerprint(), results.at("/0/partialFingerprints/primaryLocationLineHash").asText());
        JsonNode location = results.at("/0/locations/0/physicalLocation");
        assertEquals("src/%ED%95%9C%20%231.py", location.at("/artifactLocation/uri").asText());
        assertEquals(1, location.at("/region/startLine").asInt());
        assertEquals(1, location.at("/region/startColumn").asInt());
        assertEquals(1, location.at("/region/endLine").asInt());
        assertEquals(8, location.at("/region/endColumn").asInt());
    }

    @Test
    void cliAppliesDiffAndPolicyBeforeFailOn(@TempDir Path temp) throws IOException {
        Path dir = Files.createTempDirectory(Paths.get("target"), "review-cli-");
        Path source = dir.resolve("sample.py");
        Path policy = temp.resolve("policy.json");
        Path patch = temp.resolve("changes.diff");
        String path = SourceFile.normalizePath(source.toString());
        try {
            Files.write(source, "password = 'zZ9!xQ'\neval(x)\n".getBytes(StandardCharsets.UTF_8));
            Files.write(policy, ("{\"exclude\":[\"**/skip.py\"],\"rules\":{\"code-injection\":\"high\"},"
                    + "\"failOn\":\"high\"}").getBytes(StandardCharsets.UTF_8));
            Files.write(patch, ("--- a/" + path + "\n+++ b/" + path
                    + "\n@@ -2 +2 @@\n-eval(y)\n+eval(x)\n").getBytes(StandardCharsets.UTF_8));
            JsonNode log = run(1, "analyze", source.toAbsolutePath().toString(), "--format", "sarif",
                    "--diff", patch.toString(), "--config", policy.toString());
            assertEquals(1, log.at("/runs/0/results").size());
            assertEquals("code-injection", log.at("/runs/0/results/0/ruleId").asText());
            JsonNode full = run(0, "analyze", source.toAbsolutePath().toString(), "--format", "json");
            assertEquals(source.toAbsolutePath().toString(), full.get("source").asText());
            assertEquals(full.at("/findings/1/fingerprint").asText(),
                    log.at("/runs/0/results/0/partialFingerprints/primaryLocationLineHash").asText());
            JsonNode result = run(0, "analyze", path, "--format", "json", "--config", policy.toString(),
                    "--diff", patch.toString(), "--fail-on", "critical");
            assertEquals("HIGH", result.get("highestSeverity").asText());
            assertEquals(1, result.get("findings").size());
            run(0, "analyze", path, "--diff", patch.toString(), "--format", "json", "--fail-on", "high");
            assertEquals(0, run(0, "analyze", dir.resolve("skip.py").toString(), "--config", policy.toString(),
                    "--format", "json").size());
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(dir);
        }
    }
}
