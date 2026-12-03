package com.toeic.content.importing.converter.jsliteral;

import java.util.ArrayDeque;

import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Kind.*;
import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Status.*;

final class LiteralLexer {
    enum Type {
        EOF, WORD, STRING, TEMPLATE, SUBSTITUTION, NUMBER, FOREIGN_NUMBER, REGEX_TOKEN,
        LBRACE, RBRACE, LBRACKET, RBRACKET, LPAREN, RPAREN, COLON, COMMA, SEMICOLON,
        DOT, ASSIGN, ARROW, MINUS, SLASH, OP, SPREAD_TOKEN, LESS, HASHBANG, HTML_OPEN
    }

    record Token(Type type, String text, int line, int column, int offset, boolean lineBreak) { }

    private final CharSequence source;
    private final JsLiteralParser.Limits limits;
    private final ArrayDeque<Token> buffered = new ArrayDeque<>();
    private int index;
    private int line = 1;
    private int column = 1;
    private Type lastType;
    private String lastWord;

    LiteralLexer(CharSequence source, JsLiteralParser.Limits limits) {
        this.source = source;
        this.limits = limits;
        if (at(0) == '\ufeff') {
            index++;
        }
    }

    static JsLiteralParser.Diagnostic endPosition(CharSequence prefix, JsLiteralParser.Kind kind) {
        LiteralLexer lexer = new LiteralLexer(prefix, JsLiteralParser.DEFAULT_LIMITS);
        while (lexer.index < prefix.length()) {
            lexer.step();
        }
        return new JsLiteralParser.Diagnostic(kind, lexer.line, lexer.column);
    }

    Token next() {
        return buffered.isEmpty() ? scan() : buffered.removeFirst();
    }

    Type peekType() {
        return peek(1);
    }

    Type peekFollowingType() {
        return peek(1) == Type.WORD ? peek(2) : peek(1);
    }

    Type peekAfterProperty() {
        return peek(2) == Type.WORD ? peek(3) : peek(2);
    }

    private Type peek(int distance) {
        while (buffered.size() < distance) {
            buffered.addLast(scan());
        }
        var tokens = buffered.iterator();
        for (int i = 1; i < distance; i++) {
            tokens.next();
        }
        return tokens.next().type();
    }

    private Token scan() {
        int previousLine = line;
        trivia();
        int start = index;
        int startLine = line;
        int startColumn = column;
        char ch = at(0);
        String text = null;
        Type type;
        if (index == source.length()) {
            type = Type.EOF;
        } else if (match("#!") || match("<!--")) {
            type = ch == '#' ? Type.HASHBANG : Type.HTML_OPEN;
            skipLine();
        } else if (ch == '\'' || ch == '"' || ch == 96) {
            StringBuilder value = new StringBuilder();
            boolean substitution = quoted(ch, value, 0, startLine, startColumn);
            type = substitution ? Type.SUBSTITUTION : ch == 96 ? Type.TEMPLATE : Type.STRING;
            text = substitution ? null : value.toString();
        } else if (digit(ch) || (ch == '.' && digit(at(1)))) {
            type = number(start, startLine, startColumn);
            if (type == Type.NUMBER) {
                text = source.subSequence(start, index).toString();
            }
        } else if (identifierStart(codePoint())) {
            do {
                stepCodePoint();
            } while (index < source.length() && identifierPart(codePoint()));
            type = Type.WORD;
            text = source.subSequence(start, index).toString();
        } else {
            step();
            type = punctuation(ch, startLine, startColumn);
        }
        lastType = type;
        lastWord = type == Type.WORD ? text : null;
        return new Token(type, text, startLine, startColumn, start, startLine != previousLine);
    }

    private Type punctuation(char ch, int startLine, int startColumn) {
        return switch (ch) {
            case '{' -> Type.LBRACE;
            case '}' -> Type.RBRACE;
            case '[' -> Type.LBRACKET;
            case ']' -> Type.RBRACKET;
            case '(' -> Type.LPAREN;
            case ')' -> Type.RPAREN;
            case ':' -> Type.COLON;
            case ',' -> Type.COMMA;
            case ';' -> Type.SEMICOLON;
            case '.' -> match("..") ? Type.SPREAD_TOKEN : Type.DOT;
            case '=' -> {
                if (match(">")) {
                    yield Type.ARROW;
                }
                if (match("=")) {
                    match("=");
                    yield Type.OP;
                }
                yield Type.ASSIGN;
            }
            case '-' -> match("-") || match("=") ? Type.OP : Type.MINUS;
            case '/' -> {
                if (regexPosition()) {
                    skipRegex();
                    yield Type.REGEX_TOKEN;
                }
                yield Type.SLASH;
            }
            case '<' -> match("=") || match("<") ? Type.OP : Type.LESS;
            case '+', '*', '%', '?', '&', '|', '^', '!', '~', '>' -> Type.OP;
            default -> throw failure(SYNTAX_ERROR, INVALID_CHARACTER, startLine, startColumn);
        };
    }

    private boolean regexPosition() {
        if (lastType == null) {
            return true;
        }
        if (lastType == Type.WORD) {
            return "default".equals(lastWord) || "return".equals(lastWord) || "throw".equals(lastWord);
        }
        return switch (lastType) {
            case ASSIGN, ARROW, COLON, COMMA, SEMICOLON, LBRACKET, LPAREN, OP -> true;
            default -> false;
        };
    }

    private void skipRegex() {
        boolean inClass = false;
        while (index < source.length() && !lineTerminator(at(0))) {
            char ch = at(0);
            step();
            if (ch == '\\' && index < source.length() && !lineTerminator(at(0))) {
                step();
            } else if (ch == '[') {
                inClass = true;
            } else if (ch == ']') {
                inClass = false;
            } else if (ch == '/' && !inClass) {
                while (index < source.length() && identifierPart(codePoint())) {
                    stepCodePoint();
                }
                return;
            }
        }
    }

    private void trivia() {
        while (index < source.length()) {
            if (whitespace(at(0))) {
                step();
            } else if (match("//")) {
                skipLine();
            } else {
                int startLine = line;
                int startColumn = column;
                if (!match("/*")) {
                    return;
                }
                while (!match("*/")) {
                    if (index == source.length()) {
                        throw failure(SYNTAX_ERROR, UNTERMINATED_COMMENT, startLine, startColumn);
                    }
                    step();
                }
            }
        }
    }

    private void skipLine() {
        while (index < source.length() && !lineTerminator(at(0))) {
            step();
        }
    }

    private Type number(int start, int startLine, int startColumn) {
        boolean leadingZero = at(0) == '0' && digit(at(1));
        while (digit(at(0))) {
            step();
        }
        if (at(0) == '.') {
            step();
            while (digit(at(0))) {
                step();
            }
        }
        boolean incompleteExponent = false;
        if (at(0) == 'e' || at(0) == 'E') {
            step();
            if (at(0) == '+' || at(0) == '-') {
                step();
            }
            incompleteExponent = !digit(at(0));
            while (digit(at(0))) {
                step();
            }
        }
        if (index < source.length() && identifierPart(codePoint())) {
            do {
                stepCodePoint();
            } while (index < source.length() && identifierPart(codePoint()));
            return Type.FOREIGN_NUMBER;
        }
        if (leadingZero || incompleteExponent) {
            return Type.FOREIGN_NUMBER;
        }
        if (index - start > 256) {
            throw failure(REJECTED_LIMIT, NUMBER_LENGTH, startLine, startColumn);
        }
        return Type.NUMBER;
    }

    private boolean quoted(char quote, StringBuilder value, int depth, int startLine, int startColumn) {
        boolean substitution = false;
        step();
        while (index < source.length()) {
            char ch = at(0);
            if (ch == quote) {
                step();
                if (value != null && !substitution) {
                    validateSurrogates(value, startLine, startColumn);
                }
                return substitution;
            }
            if (quote == 96 && match("${")) {
                substitution = true;
                skipSubstitution(depth + 1, startLine, startColumn);
            } else if (ch == '\\') {
                int escapeLine = line;
                int escapeColumn = column;
                step();
                if (value == null || substitution) {
                    if (index < source.length()) {
                        step();
                    }
                } else {
                    escape(quote, value, escapeLine, escapeColumn);
                }
            } else if (quote != 96 && (ch == '\r' || ch == '\n')) {
                break;
            } else {
                step();
                if (value != null && !substitution) {
                    value.append(ch == '\r' ? '\n' : ch);
                }
            }
            if (value != null && value.length() > limits.maxStringLength()) {
                throw failure(REJECTED_LIMIT, STRING_LENGTH, startLine, startColumn);
            }
        }
        throw failure(SYNTAX_ERROR, UNTERMINATED_STRING, startLine, startColumn);
    }

    // Only finds the end of unsupported interpolation so later statements can be reported.
    private void skipSubstitution(int depth, int startLine, int startColumn) {
        int braces = 1;
        while (index < source.length()) {
            if (depth + braces - 1 > limits.maxDepth()) {
                throw failure(REJECTED_LIMIT, DEPTH, line, column);
            }
            trivia();
            if (index == source.length()) {
                break;
            }
            char ch = at(0);
            if (ch == '\'' || ch == '"' || ch == 96) {
                quoted(ch, null, depth + braces - 1, line, column);
            } else {
                step();
                if (ch == '{') {
                    braces++;
                } else if (ch == '}' && --braces == 0) {
                    return;
                }
            }
        }
        throw failure(SYNTAX_ERROR, UNTERMINATED_STRING, startLine, startColumn);
    }

    private void escape(char quote, StringBuilder value, int escapeLine, int escapeColumn) {
        if (index == source.length()) {
            throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
        }
        char ch = at(0);
        step();
        if (lineTerminator(ch)) {
            return;
        }
        switch (ch) {
            case 'n' -> value.append('\n');
            case 'r' -> value.append('\r');
            case 't' -> value.append('\t');
            case 'b' -> value.append('\b');
            case 'f' -> value.append('\f');
            case 'v' -> value.append('\u000b');
            case '0' -> {
                if (digit(at(0))) {
                    throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
                }
                value.append('\0');
            }
            case '\\', '\'', '"' -> value.append(ch);
            case 'x' -> value.append((char) fixedHex(2, escapeLine, escapeColumn));
            case 'u' -> {
                if (match("{")) {
                    int codePoint = 0;
                    int digits = 0;
                    while (hex(at(0)) >= 0) {
                        codePoint = (codePoint << 4) | hex(at(0));
                        if (codePoint > Character.MAX_CODE_POINT) {
                            throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
                        }
                        digits++;
                        step();
                    }
                    if (digits == 0 || !match("}")) {
                        throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
                    }
                    value.appendCodePoint(codePoint);
                } else {
                    value.append((char) fixedHex(4, escapeLine, escapeColumn));
                }
            }
            case 96, '$' -> {
                if (quote != 96) {
                    throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
                }
                value.append(ch);
            }
            default -> throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
        }
    }

    private int fixedHex(int length, int escapeLine, int escapeColumn) {
        int value = 0;
        for (int i = 0; i < length; i++) {
            int digit = hex(at(0));
            if (digit < 0) {
                throw failure(SYNTAX_ERROR, INVALID_ESCAPE, escapeLine, escapeColumn);
            }
            value = (value << 4) | digit;
            step();
        }
        return value;
    }

    private static void validateSurrogates(StringBuilder value, int line, int column) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isHighSurrogate(ch) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(ch)) {
                throw failure(SYNTAX_ERROR, UNPAIRED_SURROGATE, line, column);
            }
        }
    }

    private char at(int offset) {
        int position = index + offset;
        return position < source.length() ? source.charAt(position) : 0;
    }

    private int codePoint() {
        return Character.codePointAt(source, index);
    }

    private void stepCodePoint() {
        int width = Character.charCount(codePoint());
        index += width;
        column += width;
    }

    private void step() {
        char ch = source.charAt(index++);
        if (lineTerminator(ch)) {
            if (ch == '\r' && at(0) == '\n') {
                index++;
            }
            line++;
            column = 1;
        } else {
            column++;
        }
    }

    private boolean match(String expected) {
        for (int i = 0; i < expected.length(); i++) {
            if (at(i) != expected.charAt(i)) {
                return false;
            }
        }
        index += expected.length();
        column += expected.length();
        return true;
    }

    private static boolean identifierStart(int ch) {
        return ch == '$' || ch == '_' || Character.isUnicodeIdentifierStart(ch);
    }

    private static boolean identifierPart(int ch) {
        return ch == '$' || ch == '\u200c' || ch == '\u200d'
                || (Character.isUnicodeIdentifierPart(ch) && !Character.isIdentifierIgnorable(ch));
    }

    private static boolean digit(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static int hex(char ch) {
        if (digit(ch)) {
            return ch - '0';
        }
        if (ch >= 'a' && ch <= 'f') {
            return ch - 'a' + 10;
        }
        return ch >= 'A' && ch <= 'F' ? ch - 'A' + 10 : -1;
    }

    private static boolean lineTerminator(char ch) {
        return ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029';
    }

    private static boolean whitespace(char ch) {
        return lineTerminator(ch) || ch == '\t' || ch == '\u000b' || ch == '\f'
                || Character.getType(ch) == Character.SPACE_SEPARATOR;
    }

    private static JsLiteralParser.ParseFailure failure(JsLiteralParser.Status status,
                                                        JsLiteralParser.Kind kind, int line, int column) {
        return new JsLiteralParser.ParseFailure(status, kind, line, column);
    }
}
