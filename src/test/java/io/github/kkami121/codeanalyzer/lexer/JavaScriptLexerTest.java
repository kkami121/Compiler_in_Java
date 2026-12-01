package io.github.kkami121.codeanalyzer.lexer;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.Language;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.analysis.AnalysisReport;
import io.github.kkami121.codeanalyzer.metrics.CodeMetrics;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaScriptLexerTest {

    @Test
    void recognizesScriptAndReactExtensions() {
        assertEquals(Language.JAVASCRIPT, Language.fromFileName("app.mjs"));
        assertEquals(Language.JAVASCRIPT, Language.fromFileName("app.cjs"));
        assertEquals(Language.JSX, Language.fromFileName("App.jsx"));
        assertEquals(Language.TYPESCRIPT, Language.fromFileName("types.ts"));
        assertEquals(Language.TSX, Language.fromFileName("App.tsx"));
        assertEquals(Language.JSX, Language.fromName("react"));
    }

    @Test
    void tokenizesJavaScriptStringsRegexAndOperators() {
        String source = "#!/usr/bin/env node\nconst re = /https?:\\/\\/[^/]+/gi; // comment\n"
                + "\u00a0const re2 = prefix + /a\\/b/.source;\n"
                + "const value = obj?.name ?? `user ${id}`; const half = value / 2;\n";
        LexResult result = CodeAnalyzer.tokenize(source, Language.JAVASCRIPT);
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        List<String> regexes = result.tokens().stream().filter(t -> t.kind() == TokenKind.REGEX_LITERAL)
                .map(Token::text).collect(Collectors.toList());
        assertEquals(Arrays.asList("/https?:\\/\\/[^/]+/gi", "/a\\/b/"), regexes);
        assertTrue(result.tokens().stream().anyMatch(t -> t.isOperator("?.")));
        assertTrue(result.tokens().stream().anyMatch(t -> t.isOperator("??")));
        assertTrue(result.tokens().stream().anyMatch(t -> t.isOperator("/")));
        assertEquals(2, result.comments().size());
    }

    @Test
    void handlesReactMarkupAndNestedExpressions() {
        String source = "const App = ({name}) => (<>\n"
                + "  <button onClick={() => alert(name)}>Hi, it's {name}</button>\n"
                + "  {name && <span data-id=\"a\">ok</span>}\n"
                + "</>);\n";
        LexResult result = CodeAnalyzer.tokenize(source, Language.TSX);
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertTrue(result.tokens().stream().anyMatch(t -> t.kind() == TokenKind.STRING_LITERAL
                && t.text().contains("it's")));
        CodeMetrics metrics = CodeAnalyzer.measure(source, Language.TSX);
        assertTrue(metrics.functions().size() >= 2);
        assertEquals(0, metrics.lexErrorCount());
    }

    @Test
    void countsJavaScriptAndTypedFunctionsButDoesNotApplyJavaRules() {
        String js = "function add(a, b) { if (a) return a + b; return b; }\n"
                + "const twice = x => x * 2;\n";
        CodeMetrics metrics = CodeAnalyzer.measure(js, Language.JAVASCRIPT);
        assertEquals(2, metrics.functions().size());
        assertEquals(2, metrics.maxCyclomaticComplexity());

        String ts = "function typed(x: number): number { return x; }";
        assertEquals(1, CodeAnalyzer.measure(ts, Language.TYPESCRIPT).functions().size());
        AnalysisReport report = CodeAnalyzer.analyze(new SourceFile("App.tsx", "const App = () => <h1>Hello</h1>;"));
        assertFalse(report.rulesApplied());
        assertTrue(report.findings().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> CodeAnalyzer.parse(js, Language.JAVASCRIPT));
    }

    @Test
    void reportsUnterminatedLiteral() {
        assertFalse(CodeAnalyzer.tokenize("const x = `missing", Language.JAVASCRIPT).errors().isEmpty());
    }

    @Test
    void tsxGenericArrowIsNotMistakenForMarkup() {
        String source = "const identity = <T,>(value: T): T => value;";
        assertTrue(CodeAnalyzer.tokenize(source, Language.TSX).errors().isEmpty());
        assertEquals(1, CodeAnalyzer.measure(source, Language.TSX).functions().size());
    }
}
