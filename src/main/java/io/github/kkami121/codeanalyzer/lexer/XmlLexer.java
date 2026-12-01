package io.github.kkami121.codeanalyzer.lexer;

import io.github.kkami121.codeanalyzer.Language;

/** XML tokenizer for markup metrics; it does not validate the document against a schema. */
public final class XmlLexer implements Lexer {

    private static final String[] TAG_OPERATORS = {"/>", "?>", "</", "<", ">", "=", "/", "?", "!", ":"};

    @Override
    public LexResult tokenize(String source) {
        return new Scanner(source).run();
    }

    private static final class Scanner extends SourceScanner {
        private boolean tag;

        Scanner(String source) {
            super(source);
        }

        LexResult run() {
            while (!atEnd()) {
                if (lookingAt("<!--")) {
                    enclosed("<!--", "-->", TokenKind.COMMENT, "Unterminated XML comment");
                } else if (lookingAt("<![CDATA[")) {
                    enclosed("<![CDATA[", "]]>", TokenKind.STRING_LITERAL, "Unterminated CDATA section");
                } else if (lookingAt("<?")) {
                    enclosed("<?", "?>", TokenKind.COMMENT, "Unterminated processing instruction");
                } else if (lookingAt("<!")) {
                    enclosed("<!", ">", TokenKind.COMMENT, "Unterminated declaration");
                } else if (!tag) {
                    if (peek() == '<') {
                        tag = true;
                        scanOperator(TAG_OPERATORS);
                    } else {
                        mark();
                        while (!atEnd() && peek() != '<') {
                            advance();
                        }
                        if (!markedText().trim().isEmpty()) {
                            emit(TokenKind.STRING_LITERAL);
                        }
                    }
                } else if (Character.isWhitespace(peek()) || Character.isSpaceChar(peek())) {
                    advance();
                } else if (peek() == '\'' || peek() == '"') {
                    quoted();
                } else if (xmlNameStart(peekCodePoint())) {
                    name();
                } else if (scanOperator(TAG_OPERATORS)) {
                    Token last = tokens.get(tokens.size() - 1);
                    if (last.isOperator(">") || last.isOperator("/>")) {
                        tag = false;
                    }
                } else {
                    error(line, column, "Unrecognized XML character");
                    advanceCodePoint();
                }
            }
            if (tag) {
                error(line, column, "Unterminated XML tag");
            }
            return result(Language.XML);
        }

        private void enclosed(String start, String end, TokenKind kind, String message) {
            mark();
            advance(start.length());
            while (!atEnd() && !lookingAt(end)) {
                advance();
            }
            if (atEnd()) {
                errorAtMark(message);
            } else {
                advance(end.length());
            }
            emit(kind);
        }

        private void quoted() {
            mark();
            char quote = advance();
            while (!atEnd() && peek() != quote) {
                advance();
            }
            if (atEnd()) {
                errorAtMark("Unterminated XML attribute");
            } else {
                advance();
                emit(TokenKind.STRING_LITERAL);
            }
        }

        private void name() {
            mark();
            while (!atEnd() && xmlNamePart(peekCodePoint())) {
                advanceCodePoint();
            }
            emit(TokenKind.IDENTIFIER);
        }

        private static boolean xmlNameStart(int c) {
            return Character.isLetter(c) || c == '_' || c == ':';
        }

        private static boolean xmlNamePart(int c) {
            return xmlNameStart(c) || Character.isDigit(c) || c == '-' || c == '.';
        }
    }
}
