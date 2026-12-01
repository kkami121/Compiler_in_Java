package io.github.kkami121.codeanalyzer.lexer;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.Language;
import io.github.kkami121.codeanalyzer.SourceFile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XmlLexerTest {

    @Test
    void tokenizesWebSquareStyleMarkupWithoutApplyingJavaRules() {
        String source = "<?xml version=\"1.0\"?>\n<!-- comment -->\n"
                + "<html xmlns:w2=\"urn:websquare\"><w2:script><![CDATA[const x = 1;]]>"
                + "</w2:script><w2:data-map id='a'/></html>";
        LexResult tokens = CodeAnalyzer.tokenize(source, Language.XML);
        assertTrue(tokens.errors().isEmpty(), tokens.errors().toString());
        assertEquals(Language.XML, Language.fromFileName("screen.xml"));
        assertTrue(CodeAnalyzer.measure(source, Language.XML).tokenCount() > 0);
        assertFalse(CodeAnalyzer.analyze(new SourceFile("screen.xml", source)).rulesApplied());
    }

    @Test
    void reportsUnterminatedMarkup() {
        assertFalse(CodeAnalyzer.tokenize("<root a=\"missing", Language.XML).errors().isEmpty());
    }
}
