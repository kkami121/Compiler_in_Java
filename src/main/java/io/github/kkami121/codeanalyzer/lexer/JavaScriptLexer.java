package io.github.kkami121.codeanalyzer.lexer;

import io.github.kkami121.codeanalyzer.Language;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/** JavaScript, TypeScript and JSX/TSX tokenizer. This does not validate syntax. */
public final class JavaScriptLexer implements Lexer {

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
            "declare", "default", "delete", "do", "else", "enum", "export", "extends", "finally", "for",
            "from", "function", "get", "if", "implements", "import", "in", "instanceof", "interface",
            "keyof", "let", "new", "of", "private", "protected", "public", "readonly", "return",
            "satisfies", "set", "static", "super", "switch", "this", "throw", "try", "type", "typeof",
            "var", "void", "while", "yield"));

    private static final String[] OPERATORS = {
            ">>>=", "===", "!==", "**=", "&&=", "||=", "??=", "<<=", ">>=", ">>>", "...",
            "=>", "?.", "??", "++", "--", "&&", "||", "==", "!=", "<=", ">=", "+=", "-=",
            "*=", "/=", "%=", "&=", "|=", "^=", "<<", ">>", "**", "=", ">", "<", "!",
            "~", "?", ":", "+", "-", "*", "/", "&", "|", "^", "%", "(", ")", "{", "}",
            "[", "]", ";", ",", ".", "@", "#"
    };

    private final String languageName;
    private final boolean jsxEnabled;

    public JavaScriptLexer(String languageName, boolean jsxEnabled) {
        this.languageName = languageName;
        this.jsxEnabled = jsxEnabled;
    }

    @Override
    public LexResult tokenize(String source) {
        return new Scanner(source, languageName, jsxEnabled).run();
    }

    private enum Mode { CODE, TAG, TEXT }

    private static final class JsxFrame {
        final Mode returnMode;
        int depth;

        JsxFrame(Mode returnMode) {
            this.returnMode = returnMode;
        }
    }

    private static final class Expression {
        final Mode returnMode;
        int depth = 1;

        Expression(Mode returnMode) {
            this.returnMode = returnMode;
        }
    }

    private static final class Scanner extends SourceScanner {
        private final String languageName;
        private final boolean jsxEnabled;
        private final Deque<JsxFrame> jsx = new ArrayDeque<>();
        private final Deque<Expression> expressions = new ArrayDeque<>();
        private Mode mode = Mode.CODE;
        private boolean closingTag;

        Scanner(String source, String languageName, boolean jsxEnabled) {
            super(source);
            this.languageName = languageName;
            this.jsxEnabled = jsxEnabled;
        }

        LexResult run() {
            while (!atEnd()) {
                if (mode == Mode.TEXT) {
                    jsxText();
                } else if (mode == Mode.TAG) {
                    jsxTag();
                } else {
                    code();
                }
            }
            if (!jsx.isEmpty()) {
                error(line, column, "Unterminated JSX element");
            }
            if (!expressions.isEmpty()) {
                error(line, column, "Unterminated JSX expression");
            }
            return result(Language.fromName(languageName));
        }

        private void code() {
            char c = peek();
            if (isInlineWhitespace(c) || Character.isSpaceChar(c) || c == '\n') {
                advance();
            } else if (pos == 0 && lookingAt("#!")) {
                mark();
                while (!atEnd() && peek() != '\n') {
                    advance();
                }
                emit(TokenKind.COMMENT);
            } else if (scanCStyleComment("Unterminated comment")) {
                // Already emitted.
            } else if (jsxEnabled && c == '<' && startsJsx()) {
                jsx.push(new JsxFrame(Mode.CODE));
                closingTag = false;
                scanOperator(OPERATORS);
                mode = Mode.TAG;
            } else if (Character.isJavaIdentifierStart(peekCodePoint())) {
                word();
            } else if (isDigit(c) || (c == '.' && isDigit(peek(1)))) {
                number();
            } else if (c == '\'' || c == '"') {
                quoted(c);
            } else if (c == '`') {
                template();
            } else if (c == '/' && canStartRegex()) {
                regex();
            } else if (c == '{' && !expressions.isEmpty()) {
                expressions.peek().depth++;
                scanOperator(OPERATORS);
            } else if (c == '}' && !expressions.isEmpty()) {
                scanOperator(OPERATORS);
                if (--expressions.peek().depth == 0) {
                    mode = expressions.pop().returnMode;
                }
            } else if (!scanOperator(OPERATORS)) {
                error(line, column, "Unrecognized character: '" + new String(Character.toChars(peekCodePoint())) + "'");
                advanceCodePoint();
            }
        }

        private void jsxText() {
            if (peek() == '<') {
                closingTag = peek(1) == '/';
                scanOperator(OPERATORS);
                mode = Mode.TAG;
            } else if (peek() == '{') {
                expressions.push(new Expression(Mode.TEXT));
                scanOperator(OPERATORS);
                mode = Mode.CODE;
            } else {
                mark();
                while (!atEnd() && peek() != '<' && peek() != '{') {
                    advance();
                }
                if (!markedText().trim().isEmpty()) {
                    emit(TokenKind.STRING_LITERAL);
                }
            }
        }

        private void jsxTag() {
            char c = peek();
            if (isInlineWhitespace(c) || Character.isSpaceChar(c) || c == '\n') {
                advance();
            } else if (c == '>') {
                boolean selfClosing = previousNonWhitespace() == '/';
                scanOperator(OPERATORS);
                JsxFrame frame = jsx.peek();
                if (closingTag) {
                    frame.depth--;
                } else if (!selfClosing) {
                    frame.depth++;
                }
                if (frame.depth == 0) {
                    mode = jsx.pop().returnMode;
                } else {
                    mode = Mode.TEXT;
                }
            } else if (c == '{') {
                expressions.push(new Expression(Mode.TAG));
                scanOperator(OPERATORS);
                mode = Mode.CODE;
            } else if (Character.isJavaIdentifierStart(peekCodePoint())) {
                word();
            } else if (isDigit(c)) {
                number();
            } else if (c == '\'' || c == '"') {
                quoted(c);
            } else if (!scanOperator(OPERATORS)) {
                error(line, column, "Unrecognized JSX character");
                advanceCodePoint();
            }
        }

        private char previousNonWhitespace() {
            for (int index = pos - 1; index >= 0; index--) {
                if (!Character.isWhitespace(source.charAt(index)) && !Character.isSpaceChar(source.charAt(index))) {
                    return source.charAt(index);
                }
            }
            return 0;
        }

        private boolean startsJsx() {
            char next = peek(1);
            if (!(Character.isJavaIdentifierStart(next) || next == '>')) {
                return false;
            }
            if (languageName.equals("tsx") && looksLikeTypeParameters()) {
                return false;
            }
            Token previous = lastCodeToken();
            if (previous == null) {
                return true;
            }
            if (previous.kind() == TokenKind.KEYWORD) {
                return previous.text().equals("return") || previous.text().equals("default")
                        || previous.text().equals("yield");
            }
            return previous.kind() == TokenKind.OPERATOR && Arrays.asList(
                    "=", "=>", "(", "[", "{", ",", ":", "?", "&&", "||", "??").contains(previous.text());
        }

        private boolean looksLikeTypeParameters() {
            int index = pos + 1;
            while (index < source.length() && Character.isJavaIdentifierPart(source.charAt(index))) {
                index++;
            }
            while (index < source.length() && Character.isWhitespace(source.charAt(index))) {
                index++;
            }
            return index < source.length() && (source.charAt(index) == ','
                    || source.startsWith("extends ", index));
        }

        private Token lastCodeToken() {
            for (int index = tokens.size() - 1; index >= 0; index--) {
                if (tokens.get(index).kind().isCode()) {
                    return tokens.get(index);
                }
            }
            return null;
        }

        private boolean canStartRegex() {
            Token previous = lastCodeToken();
            if (previous == null) {
                return true;
            }
            if (previous.kind() == TokenKind.KEYWORD) {
                return Arrays.asList("return", "throw", "case", "delete", "typeof", "void", "yield").contains(previous.text());
            }
            return previous.kind() == TokenKind.OPERATOR && !Arrays.asList(
                    ")", "]", "}", "++", "--", ".", "?.").contains(previous.text());
        }

        private void word() {
            mark();
            while (!atEnd() && Character.isJavaIdentifierPart(peekCodePoint())) {
                advanceCodePoint();
            }
            String value = markedText();
            emit(value.equals("true") || value.equals("false") ? TokenKind.BOOLEAN_LITERAL
                    : value.equals("null") ? TokenKind.NULL_LITERAL
                    : KEYWORDS.contains(value) ? TokenKind.KEYWORD : TokenKind.IDENTIFIER);
        }

        private void number() {
            mark();
            boolean floating = peek() == '.';
            if (peek() == '0' && "xXbBoO".indexOf(peek(1)) >= 0) {
                advance(2);
                int start = pos;
                while (Character.isLetterOrDigit(peek()) || peek() == '_') {
                    advance();
                }
                if (start == pos) {
                    errorAtMark("Invalid numeric literal");
                }
            } else {
                while (isDigit(peek()) || peek() == '_') {
                    advance();
                }
                if (peek() == '.') {
                    floating = true;
                    advance();
                    while (isDigit(peek()) || peek() == '_') {
                        advance();
                    }
                }
                if (peek() == 'e' || peek() == 'E') {
                    floating = true;
                    advance();
                    if (peek() == '+' || peek() == '-') {
                        advance();
                    }
                    while (isDigit(peek()) || peek() == '_') {
                        advance();
                    }
                }
            }
            if (peek() == 'n') {
                advance();
            }
            emit(floating ? TokenKind.FLOAT_LITERAL : TokenKind.INTEGER_LITERAL);
        }

        private void quoted(char quote) {
            mark();
            advance();
            while (!atEnd() && peek() != quote && peek() != '\n' && peek() != '\r') {
                if (peek() == '\\') {
                    advance(2);
                } else {
                    advance();
                }
            }
            if (peek() != quote) {
                errorAtMark("Unterminated string literal");
            } else {
                advance();
                emit(TokenKind.STRING_LITERAL);
            }
        }

        private void template() {
            mark();
            advance();
            while (!atEnd() && peek() != '`') {
                if (peek() == '\\') {
                    advance(2);
                } else {
                    advance();
                }
            }
            if (atEnd()) {
                errorAtMark("Unterminated template literal");
            } else {
                advance();
                emit(TokenKind.STRING_LITERAL);
            }
        }

        private void regex() {
            mark();
            advance();
            boolean characterClass = false;
            while (!atEnd() && peek() != '\n' && peek() != '\r') {
                char c = peek();
                if (c == '\\') {
                    advance(2);
                } else if (c == '[') {
                    characterClass = true;
                    advance();
                } else if (c == ']') {
                    characterClass = false;
                    advance();
                } else if (c == '/' && !characterClass) {
                    advance();
                    while (Character.isJavaIdentifierPart(peekCodePoint())) {
                        advanceCodePoint();
                    }
                    emit(TokenKind.REGEX_LITERAL);
                    return;
                } else {
                    advance();
                }
            }
            errorAtMark("Unterminated regular expression");
        }
    }
}
