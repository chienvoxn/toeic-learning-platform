package com.toeic.content.importing.converter.jsliteral;

import com.toeic.content.importing.core.Sha256;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Kind.*;
import static com.toeic.content.importing.converter.jsliteral.LiteralLexer.Type.*;

/** Reads a restricted sequence of JavaScript literal declarations as data. */
public final class JsLiteralParser {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_DEPTH = 64;
    public static final Limits DEFAULT_LIMITS = new Limits(MAX_BYTES, MAX_DEPTH, 250_000,
            1024 * 1024, 100_000, 100);

    public record Limits(int maxBytes, int maxDepth, int maxNodes, int maxStringLength,
                         int maxContainerEntries, int maxDiagnostics) {
        public Limits {
            if (maxBytes < 1 || maxBytes > MAX_BYTES || maxDepth < 1 || maxDepth > MAX_DEPTH
                    || maxNodes < 1 || maxNodes > 250_000 || maxStringLength < 0
                    || maxStringLength > MAX_BYTES || maxContainerEntries < 0
                    || maxContainerEntries > 250_000 || maxDiagnostics < 0 || maxDiagnostics > 10_000) {
                throw new IllegalArgumentException("Invalid JS literal limits");
            }
        }
    }

    public enum Status { SUPPORTED, UNSUPPORTED, REJECTED_LIMIT, SYNTAX_ERROR }

    public enum Kind {
        FILE_SIZE, DEPTH, NODE_COUNT, STRING_LENGTH, CONTAINER_ENTRIES, NUMBER_LENGTH,
        INVALID_UTF8, INVALID_CHARACTER, UNTERMINATED_STRING, UNTERMINATED_COMMENT,
        INVALID_ESCAPE, UNPAIRED_SURROGATE, EXPECTED_TOKEN, DUPLICATE_KEY,
        CALL, METHOD_CALL, PROPERTY_ACCESS, INDEX_ACCESS, REFERENCE, OPERATOR,
        FUNCTION, ARROW_FUNCTION, CLASS, EXECUTABLE_KEYWORD, CONTROL_FLOW, IMPORT,
        EXECUTION_API, TEMPLATE_SUBSTITUTION, TAGGED_TEMPLATE, PARENTHESES, REGEX,
        COMPUTED_KEY, SHORTHAND, METHOD, ACCESSOR, SPREAD, ELISION, NUMBER_FORM,
        SHEBANG, HTML_COMMENT, JSX, LABEL, TOP_LEVEL_STATEMENT
    }

    /** Positions are one-based UTF-16 line and column coordinates. */
    public record Diagnostic(Kind kind, int line, int column) { }

    public enum Form { CONST, LET, VAR, EXPORT_CONST, EXPORT_DEFAULT, MODULE_EXPORTS }

    /** Each statement retains its form and binding name. Anonymous exports have a null name. */
    public static final class Statement {
        private final Form form;
        private final String name;
        private final Object value;

        private Statement(Form form, String name, Object value) {
            this.form = form;
            this.name = name;
            this.value = value;
        }

        public Form form() { return form; }
        public String name() { return name; }
        public Object value() { return value; }
    }

    public static final class Result {
        private final Status status;
        private final List<Statement> tree;
        private final List<Diagnostic> diagnostics;
        private final Map<Kind, Integer> counts;
        private final int totalDiagnostics;
        private final String sha256;

        private Result(Status status, List<Statement> statements, Report report, String sha256) {
            this.status = status;
            this.tree = status == Status.SUPPORTED ? List.copyOf(statements) : null;
            this.diagnostics = List.copyOf(report.diagnostics);
            this.counts = Collections.unmodifiableMap(new EnumMap<>(report.counts));
            this.totalDiagnostics = report.total;
            this.sha256 = sha256;
        }

        public Status status() { return status; }
        public List<Statement> tree() { return tree; }
        public List<Diagnostic> diagnostics() { return diagnostics; }
        public Map<Kind, Integer> counts() { return counts; }
        public int totalDiagnostics() { return totalDiagnostics; }
        public String sha256() { return sha256; }
    }

    private final Limits limits;

    public JsLiteralParser() {
        this(DEFAULT_LIMITS);
    }

    public JsLiteralParser(Limits limits) {
        this.limits = Objects.requireNonNull(limits);
    }

    /** The caller supplies the complete UTF-8 input and must leave it untouched during parsing. */
    public Result parse(byte[] source) {
        String checksum = checksum(source);
        Report report = new Report(limits.maxDiagnostics());
        if (source.length > limits.maxBytes()) {
            report.add(FILE_SIZE, 1, 1);
            return new Result(Status.REJECTED_LIMIT, List.of(), report, checksum);
        }
        CharBuffer decoded = CharBuffer.allocate(source.length);
        var decoder = StandardCharsets.UTF_8.newDecoder();
        var outcome = decoder.decode(ByteBuffer.wrap(source), decoded, true);
        if (outcome.isError()) {
            decoded.flip();
            Diagnostic location = LiteralLexer.endPosition(decoded, INVALID_UTF8);
            report.add(location.kind(), location.line(), location.column());
            return new Result(Status.SYNTAX_ERROR, List.of(), report, checksum);
        }
        decoded.flip();
        Reader reader = new Reader(new LiteralLexer(decoded, limits), report, limits);
        Status status = reader.read();
        return new Result(status, reader.statements, report, checksum);
    }

    private static String checksum(byte[] source) {
        try {
            return Sha256.digest(new ByteArrayInputStream(source)).sha256();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    private static final class Report {
        private final int maximum;
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private final EnumMap<Kind, Integer> counts = new EnumMap<>(Kind.class);
        private int total;

        private Report(int maximum) {
            this.maximum = maximum;
        }

        private void add(Kind kind, int line, int column) {
            total++;
            counts.merge(kind, 1, Integer::sum);
            if (diagnostics.size() < maximum) {
                diagnostics.add(new Diagnostic(kind, line, column));
            }
        }
    }

    static final class ParseFailure extends RuntimeException {
        final Status status;
        final Diagnostic diagnostic;

        ParseFailure(Status status, Kind kind, int line, int column) {
            super(null, null, false, false);
            this.status = status;
            this.diagnostic = new Diagnostic(kind, line, column);
        }
    }

    private static final class Reader {
        private static final Set<String> CONTROL = Set.of("with", "for", "while", "do", "if", "else",
                "switch", "case", "default", "try", "catch", "finally", "throw", "return", "break",
                "continue", "debugger");
        private static final Set<String> EXECUTABLE = Set.of("async", "await", "yield", "new", "this",
                "super", "typeof", "void", "delete", "in", "instanceof");
        private static final Set<String> APIS = Set.of("eval", "Function", "require", "process", "globalThis");
        private static final Set<String> RESERVED = Set.of("const", "let", "var", "export", "import",
                "function", "class", "extends", "true", "false", "null", "enum", "implements", "interface",
                "package", "private", "protected", "public", "static");

        private final LiteralLexer lexer;
        private final Report report;
        private final Limits limits;
        private final List<Statement> statements = new ArrayList<>();
        private final ArrayDeque<LiteralLexer.Type> delimiters = new ArrayDeque<>();
        private LiteralLexer.Token token;
        private LiteralLexer.Token previous;
        private int nodes;
        private Status status = Status.SUPPORTED;

        Reader(LiteralLexer lexer, Report report, Limits limits) {
            this.lexer = lexer;
            this.report = report;
            this.limits = limits;
        }

        Status read() {
            try {
                token = lexer.next();
                while (token.type() != EOF) {
                    int start = token.offset();
                    try {
                        Statement statement = statement();
                        if (status == Status.SUPPORTED) {
                            statements.add(statement);
                        }
                    } catch (ParseFailure failure) {
                        if (failure.status != Status.UNSUPPORTED) {
                            throw failure;
                        }
                        record(failure);
                        statements.clear();
                        recover(start, failure.diagnostic);
                    }
                }
            } catch (ParseFailure failure) {
                record(failure);
            }
            return status;
        }

        private void record(ParseFailure failure) {
            Diagnostic issue = failure.diagnostic;
            report.add(issue.kind(), issue.line(), issue.column());
            if (status == Status.SUPPORTED || failure.status == Status.REJECTED_LIMIT) {
                status = failure.status;
            }
        }

        private Statement statement() {
            Form form;
            String name = null;
            if (word("export")) {
                advance();
                if (word("default")) {
                    form = Form.EXPORT_DEFAULT;
                    advance();
                } else if (word("const")) {
                    form = Form.EXPORT_CONST;
                    advance();
                    name = binding();
                    assignment();
                } else {
                    throw unsupported(TOP_LEVEL_STATEMENT);
                }
            } else if (word("module")) {
                advance();
                if (token.type() != DOT) {
                    throw unsupported(classify(true));
                }
                advance();
                if (!word("exports")) {
                    throw unsupported(PROPERTY_ACCESS);
                }
                advance();
                assignment();
                form = Form.MODULE_EXPORTS;
            } else if (word("const") || word("let") || word("var")) {
                form = switch (token.text()) {
                    case "const" -> Form.CONST;
                    case "let" -> Form.LET;
                    default -> Form.VAR;
                };
                advance();
                name = binding();
                assignment();
            } else {
                throw unsupported(classify(true));
            }
            Object value = value();
            if (token.type() == SEMICOLON) {
                advance();
            } else if (token.type() != EOF && (!token.lineBreak() || continuation())) {
                throw unsupported(classify(false));
            }
            return new Statement(form, name, value);
        }

        private String binding() {
            if (token.type() != WORD || RESERVED.contains(token.text()) || CONTROL.contains(token.text())
                    || (EXECUTABLE.contains(token.text()) && !word("async"))) {
                throw unsupported(TOP_LEVEL_STATEMENT);
            }
            String name = token.text();
            advance();
            return name;
        }

        private void assignment() {
            if (token.type() != ASSIGN) {
                throw unsupported(classify(false));
            }
            advance();
        }

        private Object value() {
            if (++nodes > limits.maxNodes()) {
                throw limit(NODE_COUNT);
            }
            return switch (token.type()) {
                case LBRACE -> object();
                case LBRACKET -> array();
                case STRING, TEMPLATE -> takeText();
                case NUMBER -> number(false);
                case MINUS -> negative();
                case WORD -> switch (token.text()) {
                    case "true" -> takeConstant(Boolean.TRUE);
                    case "false" -> takeConstant(Boolean.FALSE);
                    case "null" -> takeConstant(null);
                    default -> throw unsupported(classify(false));
                };
                case EOF, RBRACE, RBRACKET -> throw syntax(EXPECTED_TOKEN);
                default -> throw unsupported(classify(false));
            };
        }

        private Object object() {
            advance();
            Map<String, Object> entries = new LinkedHashMap<>();
            int size = 0;
            while (token.type() != RBRACE) {
                if (size++ == limits.maxContainerEntries()) {
                    throw limit(CONTAINER_ENTRIES);
                }
                int depth = delimiters.size();
                try {
                    LiteralLexer.Token keyLocation = token;
                    String key = objectKey();
                    if (entries.containsKey(key)) {
                        throw failure(Status.UNSUPPORTED, DUPLICATE_KEY, keyLocation);
                    }
                    advance();
                    entries.put(key, value());
                    requireEntryEnd(RBRACE);
                } catch (ParseFailure failure) {
                    recoverEntry(failure, depth, RBRACE);
                }
                consumeComma();
            }
            advance();
            return Collections.unmodifiableMap(entries);
        }

        private String objectKey() {
            LiteralLexer.Token keyLocation = token;
            String key = switch (token.type()) {
                case WORD, STRING -> takeText();
                case NUMBER -> integerKey();
                case LBRACKET -> throw unsupported(COMPUTED_KEY);
                case EOF -> throw syntax(EXPECTED_TOKEN);
                default -> throw unsupported(classify(false));
            };
            if (token.type() == COLON) {
                return key;
            }
            if (token.type() == LPAREN) {
                throw failure(Status.UNSUPPORTED, METHOD, keyLocation);
            }
            if (keyLocation.type() == WORD && (key.equals("get") || key.equals("set"))
                    && (token.type() == WORD || token.type() == STRING
                    || token.type() == NUMBER || token.type() == LBRACKET)) {
                throw failure(Status.UNSUPPORTED, ACCESSOR, keyLocation);
            }
            if (keyLocation.type() == WORD && (token.type() == COMMA || token.type() == RBRACE)) {
                throw failure(Status.UNSUPPORTED, SHORTHAND, keyLocation);
            }
            throw syntax(EXPECTED_TOKEN);
        }

        private Object array() {
            advance();
            List<Object> elements = new ArrayList<>();
            int size = 0;
            while (token.type() != RBRACKET) {
                if (size++ == limits.maxContainerEntries()) {
                    throw limit(CONTAINER_ENTRIES);
                }
                int depth = delimiters.size();
                try {
                    if (token.type() == COMMA) {
                        throw unsupported(ELISION);
                    }
                    elements.add(value());
                    requireEntryEnd(RBRACKET);
                } catch (ParseFailure failure) {
                    recoverEntry(failure, depth, RBRACKET);
                }
                consumeComma();
            }
            advance();
            return Collections.unmodifiableList(elements);
        }

        private void requireEntryEnd(LiteralLexer.Type close) {
            if (token.type() != close && token.type() != COMMA) {
                if (continuation() || token.type() == HASHBANG || token.type() == HTML_OPEN) {
                    throw unsupported(classify(false));
                }
                throw syntax(EXPECTED_TOKEN);
            }
        }

        private void consumeComma() {
            if (token.type() == COMMA) {
                advance();
            }
        }

        private void recoverEntry(ParseFailure failure, int depth, LiteralLexer.Type close) {
            if (failure.status != Status.UNSUPPORTED) {
                throw failure;
            }
            record(failure);
            while (token.type() != EOF
                    && !(delimiters.size() == depth && (token.type() == COMMA || token.type() == close))) {
                reportNestedForbiddenToken(failure.diagnostic);
                advance();
            }
            if (token.type() == EOF) {
                throw syntax(EXPECTED_TOKEN);
            }
        }

        private String integerKey() {
            String key = token.text();
            if (key.indexOf('.') >= 0 || key.indexOf('e') >= 0 || key.indexOf('E') >= 0) {
                throw unsupported(NUMBER_FORM);
            }
            advance();
            return key;
        }

        private BigDecimal negative() {
            LiteralLexer.Token minus = token;
            advance();
            if (token.type() == FOREIGN_NUMBER) {
                throw unsupported(NUMBER_FORM);
            }
            if (token.type() != NUMBER) {
                throw failure(Status.UNSUPPORTED, OPERATOR, minus);
            }
            return number(true);
        }

        private BigDecimal number(boolean negative) {
            BigDecimal value;
            try {
                value = new BigDecimal(negative ? "-" + token.text() : token.text());
            } catch (NumberFormatException invalid) {
                throw unsupported(NUMBER_FORM);
            }
            advance();
            return value;
        }

        private String takeText() {
            String value = token.text();
            advance();
            return value;
        }

        private Object takeConstant(Object value) {
            advance();
            return value;
        }

        private boolean word(String word) {
            return token.type() == WORD && token.text().equals(word);
        }

        private boolean continuation() {
            return switch (token.type()) {
                case DOT, LBRACKET, LPAREN, TEMPLATE, SUBSTITUTION, OP, ASSIGN, ARROW, MINUS, SLASH,
                        COLON, COMMA, LESS -> true;
                case WORD -> word("in") || word("instanceof");
                default -> false;
            };
        }

        private Kind classify(boolean topLevel) {
            return switch (token.type()) {
                case WORD -> classifyWord(topLevel);
                case DOT -> lexer.peekFollowingType() == LPAREN ? METHOD_CALL : PROPERTY_ACCESS;
                case LBRACKET -> INDEX_ACCESS;
                case LPAREN -> previous != null && (previous.type() == WORD || previous.type() == RPAREN
                        || previous.type() == RBRACKET || previous.type() == RBRACE || previous.type() == STRING
                        || previous.type() == NUMBER || previous.type() == TEMPLATE)
                        ? CALL : PARENTHESES;
                case TEMPLATE -> TAGGED_TEMPLATE;
                case SUBSTITUTION -> TEMPLATE_SUBSTITUTION;
                case SPREAD_TOKEN -> SPREAD;
                case FOREIGN_NUMBER -> NUMBER_FORM;
                case ARROW -> ARROW_FUNCTION;
                case REGEX_TOKEN -> REGEX;
                case SLASH, OP, MINUS, ASSIGN, COMMA, COLON -> OPERATOR;
                case LESS -> topLevel || previous == null || previous.type() == ASSIGN
                        || previous.type() == LBRACKET || previous.type() == COLON || previous.type() == COMMA
                        ? JSX : OPERATOR;
                case HASHBANG -> SHEBANG;
                case HTML_OPEN -> HTML_COMMENT;
                default -> TOP_LEVEL_STATEMENT;
            };
        }

        private Kind classifyWord(boolean topLevel) {
            String word = token.text();
            if (CONTROL.contains(word)) {
                return CONTROL_FLOW;
            }
            if (EXECUTABLE.contains(word)) {
                return EXECUTABLE_KEYWORD;
            }
            return switch (word) {
                case "function" -> FUNCTION;
                case "class" -> CLASS;
                case "import" -> IMPORT;
                case "NaN", "Infinity" -> NUMBER_FORM;
                default -> {
                    if (APIS.contains(word)) {
                        yield EXECUTION_API;
                    }
                    yield switch (lexer.peekType()) {
                        case ARROW -> ARROW_FUNCTION;
                        case LPAREN -> CALL;
                        case DOT -> lexer.peekAfterProperty() == LPAREN ? METHOD_CALL : PROPERTY_ACCESS;
                        case LBRACKET -> INDEX_ACCESS;
                        case TEMPLATE, SUBSTITUTION -> TAGGED_TEMPLATE;
                        case COLON -> topLevel ? LABEL : REFERENCE;
                        default -> REFERENCE;
                    };
                }
            };
        }

        /**
         * Synchronizes at statement boundaries after a diagnosed rejection. Skipped tokens
         * are never converted to values. Expression-shaped syntax can span multiple lines.
         */
        private void recover(int start, Diagnostic primary) {
            while (token.type() != EOF) {
                if (delimiters.isEmpty() && token.offset() > start) {
                    if (token.type() == SEMICOLON) {
                        advance();
                        return;
                    }
                    if (token.lineBreak() && !continuation()) {
                        return;
                    }
                }
                reportNestedForbiddenToken(primary);
                advance();
                if (delimiters.isEmpty() && previous.type() == RBRACE
                        && (word("const") || word("let") || word("var") || word("export") || word("module"))) {
                    return;
                }
            }
        }

        private void reportNestedForbiddenToken(Diagnostic primary) {
            if (token.line() == primary.line() && token.column() == primary.column()) {
                return;
            }
            Kind kind = switch (token.type()) {
                case DOT -> previous.line() == primary.line() && previous.column() == primary.column()
                        && (primary.kind() == METHOD_CALL || primary.kind() == PROPERTY_ACCESS
                        || primary.kind() == EXECUTION_API) ? null : classify(false);
                case ARROW -> primary.kind() == ARROW_FUNCTION ? null : ARROW_FUNCTION;
                case SPREAD_TOKEN -> SPREAD;
                case SUBSTITUTION -> TEMPLATE_SUBSTITUTION;
                case REGEX_TOKEN -> REGEX;
                case HASHBANG -> SHEBANG;
                case HTML_OPEN -> HTML_COMMENT;
                case WORD -> APIS.contains(token.text()) && lexer.peekType() != COLON
                        && previous.type() != DOT ? EXECUTION_API : null;
                default -> null;
            };
            if (kind != null) {
                report.add(kind, token.line(), token.column());
            }
        }

        private void advance() {
            LiteralLexer.Type closing = switch (token.type()) {
                case LBRACE -> RBRACE;
                case LBRACKET -> RBRACKET;
                case LPAREN -> RPAREN;
                default -> null;
            };
            if (closing != null) {
                if (delimiters.size() == limits.maxDepth()) {
                    throw limit(DEPTH);
                }
                delimiters.push(closing);
            } else if (!delimiters.isEmpty() && delimiters.peek() == token.type()) {
                delimiters.pop();
            }
            previous = token;
            token = lexer.next();
        }

        private ParseFailure unsupported(Kind kind) {
            return failure(Status.UNSUPPORTED, kind, token);
        }

        private ParseFailure syntax(Kind kind) {
            return failure(Status.SYNTAX_ERROR, kind, token);
        }

        private ParseFailure limit(Kind kind) {
            return failure(Status.REJECTED_LIMIT, kind, token);
        }

        private static ParseFailure failure(Status status, Kind kind, LiteralLexer.Token location) {
            return new ParseFailure(status, kind, location.line(), location.column());
        }
    }
}
