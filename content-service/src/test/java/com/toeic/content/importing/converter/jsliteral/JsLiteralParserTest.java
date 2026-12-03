package com.toeic.content.importing.converter.jsliteral;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Form.*;
import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Kind.*;
import static com.toeic.content.importing.converter.jsliteral.JsLiteralParser.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class JsLiteralParserTest {
    private static final long FUZZ_SEED = 0x45564f22L;
    private final JsLiteralParser parser = new JsLiteralParser();

    @Test
    void readsEveryStatementFormInSourceOrderWithAndWithoutSemicolons() {
        var result = parse("""
                const one = 1; let two = true;
                var three = false
                export const four = "value";
                export default null
                module.exports = []
                """);
        assertEquals(SUPPORTED, result.status());
        assertEquals(List.of(CONST, LET, VAR, EXPORT_CONST, EXPORT_DEFAULT, MODULE_EXPORTS),
                result.tree().stream().map(JsLiteralParser.Statement::form).toList());
        assertEquals(Arrays.asList("one", "two", "three", "four", null, null),
                result.tree().stream().map(JsLiteralParser.Statement::name).toList());
        assertEquals(Arrays.asList(new BigDecimal("1"), true, false, "value", null, List.of()),
                result.tree().stream().map(JsLiteralParser.Statement::value).toList());
        assertTrue(result.diagnostics().isEmpty());
    }

    @Test
    void readsOrderedKeysNestedArraysNullAndTrailingCommasIntoImmutableCollections() {
        var result = parse("const données = {'single': [null, [true,],], \"double\": {}, chữ: 2, 中文: 3, 42: false,};");
        assertEquals(SUPPORTED, result.status());
        assertEquals("données", result.tree().getFirst().name());
        var values = assertInstanceOf(Map.class, result.tree().getFirst().value());
        assertEquals(List.of("single", "double", "chữ", "中文", "42"), List.copyOf(values.keySet()));
        assertEquals(Arrays.asList(null, List.of(true)), values.get("single"));
        assertEquals(Map.of(), values.get("double"));
        assertEquals(new BigDecimal("2"), values.get("chữ"));
        assertEquals(new BigDecimal("3"), values.get("中文"));
        assertEquals(false, values.get("42"));
        assertThrows(UnsupportedOperationException.class, result.tree()::clear);
        assertThrows(UnsupportedOperationException.class, values::clear);
        assertThrows(UnsupportedOperationException.class, ((Map<?, ?>) values.get("double"))::clear);
        assertThrows(UnsupportedOperationException.class, ((List<?>) values.get("single"))::clear);
    }

    @Test
    void preservesPrototypeLikeKeysAsOrdinaryMapEntries() {
        var object = assertInstanceOf(Map.class,
                value("export default {__proto__: {keep: true}, constructor: null, other: 'visible'};"));
        assertEquals(List.of("__proto__", "constructor", "other"), List.copyOf(object.keySet()));
        assertEquals(Map.of("keep", true), object.get("__proto__"));
        assertNull(object.get("constructor"));
        assertEquals("visible", object.get("other"));
    }

    @Test
    void readsAllStringEscapesAndLineContinuations() {
        String escaped = "\\n\\r\\t\\b\\f\\v\\0\\\\\\'\\\"\\x41\\u4E2D\\u{1F600}\\uD83D\\uDE00";
        assertEquals("\n\r\t\b\f\u000b\0\\'\"A中😀😀", value("export default '" + escaped + "';"));
        assertEquals("abcd", value("export default 'a\\\r\nb\\\nc\\" + (char) 0x2028 + "d';"));
    }

    @Test
    void readsEscapedSlashAndIdentityEscapesAcrossQuoteTypes() {
        assertEquals("https://example.test/a-b/$1`q",
                value("export default \"https:\\/\\/example.test\\/a\\-b\\/\\$1\\`\\q\";"));
        assertEquals("a/b$c`d\\q".replace("\\q", "q"), value("export default 'a\\/b\\$c\\`d\\q';"));
    }

    @Test
    void readsPlainTemplatesAndPreservesUnicodeSeparatorsInQuotedStrings() {
        assertEquals("Việt\n中文 " + (char) 96 + " ${plain}", value("export default `"
                + "Việt\r\n中文 \\` \\${plain}`;"));
        String separators = "a" + (char) 0x2028 + "b" + (char) 0x2029 + "c";
        assertEquals(separators, value("export default '" + separators + "';"));
        assertEquals("a\0b", value("export default 'a\0b';"));
    }

    @Test
    void readsExactDecimalNumbersWithLeadingDotTrailingDotAndExponent() {
        assertEquals(Stream.of("-.25", "1.5", "2e+4", "-3E-2", "4.", "9007199254740993")
                        .map(BigDecimal::new).toList(),
                value("export default [-.25, 1.5, 2e+4, -3E-2, 4., 9007199254740993];"));
    }

    @Test
    void readsBomAndCommentsBetweenGrammarTokensWithBothNewlineStyles() {
        var result = parse("\ufeff/*before*/ export // form\r\n const /*name*/ 中文 /*equals*/ = "
                + "/*value*/ { /*key*/ one /*colon*/ : // before item\n"
                + "[ /*before item*/ 1 /*comma*/, // trailing\r\n] /*close*/ } // semicolon\n;"
                + "// final comment");
        assertEquals(SUPPORTED, result.status());
        assertEquals("中文", result.tree().getFirst().name());
        assertEquals(Map.of("one", List.of(BigDecimal.ONE)), result.tree().getFirst().value());
        assertEquals(SUPPORTED, parse("/* comment only */").status());
    }

    static Stream<Arguments> unsupportedForms() {
        return Stream.of(
                Arguments.of("@pushSet('synthetic', []);", CALL),
                Arguments.of("const a=@rows.map(row => row);", METHOD_CALL),
                Arguments.of("const a=[1]@.map(f);", METHOD_CALL),
                Arguments.of("const a=@rows.forEach(f);", METHOD_CALL),
                Arguments.of("const a=@rows.concat([]);", METHOD_CALL),
                Arguments.of("const a=@thing.value;", PROPERTY_ACCESS),
                Arguments.of("const a=@thing[0];", INDEX_ACCESS),
                Arguments.of("const a=@undefined;", REFERENCE),
                Arguments.of("const corrections = {item: @other};", REFERENCE),
                Arguments.of("const a=1@+2;", OPERATOR),
                Arguments.of("const a=1@-2;", OPERATOR),
                Arguments.of("const a=1@*2;", OPERATOR),
                Arguments.of("const a=1@/2;", OPERATOR),
                Arguments.of("const a=1@%2;", OPERATOR),
                Arguments.of("const a=true@?1:2;", OPERATOR),
                Arguments.of("const a=true@&&false;", OPERATOR),
                Arguments.of("const a=true@||false;", OPERATOR),
                Arguments.of("const a=null@??1;", OPERATOR),
                Arguments.of("const a=@!true;", OPERATOR),
                Arguments.of("const a=@~1;", OPERATOR),
                Arguments.of("const a=1@++;", OPERATOR),
                Arguments.of("const a=1@--;", OPERATOR),
                Arguments.of("const a=1@<2;", OPERATOR),
                Arguments.of("const a=1@===2;", OPERATOR),
                Arguments.of("const a=1@,b=2;", OPERATOR),
                Arguments.of("const a=1@=2;", OPERATOR),
                Arguments.of("const a=@function(){};", FUNCTION),
                Arguments.of("const a=@x=>x;", ARROW_FUNCTION),
                Arguments.of("const a=@(()=>{})();", PARENTHESES),
                Arguments.of("const a=@(1);", PARENTHESES),
                Arguments.of("const a=@class Named {};", CLASS),
                Arguments.of("const a=@async x=>x;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@await value;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@yield value;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@new Function('return 1');", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@this;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@super.x;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@typeof value;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@void 0;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@delete value.x;", EXECUTABLE_KEYWORD),
                Arguments.of("const a='k' @in {};", EXECUTABLE_KEYWORD),
                Arguments.of("const a={} @instanceof Object;", EXECUTABLE_KEYWORD),
                Arguments.of("const a=@eval('1');", EXECUTION_API),
                Arguments.of("const a=@Function('return 1');", EXECUTION_API),
                Arguments.of("const a=@require('child_process');", EXECUTION_API),
                Arguments.of("const a=@process.exit();", EXECUTION_API),
                Arguments.of("const a=@globalThis;", EXECUTION_API),
                Arguments.of("@import x from 'synthetic';", IMPORT),
                Arguments.of("const a=@import('synthetic');", IMPORT),
                Arguments.of("@with(obj){}", CONTROL_FLOW),
                Arguments.of("@while(true){}", CONTROL_FLOW),
                Arguments.of("@for(;;){}", CONTROL_FLOW),
                Arguments.of("@if(true){}", CONTROL_FLOW),
                Arguments.of("@try{}catch(e){}", CONTROL_FLOW),
                Arguments.of("@throw 'synthetic';", CONTROL_FLOW),
                Arguments.of("@debugger;", CONTROL_FLOW),
                Arguments.of("@named: while(true){}", LABEL),
                Arguments.of("const a=@/[;{}]/gi;", REGEX),
                Arguments.of("const a={ @get x(){ return 1; }};", ACCESSOR),
                Arguments.of("const a={ @set x(v){} };", ACCESSOR),
                Arguments.of("const a={ @method(){}};", METHOD),
                Arguments.of("const a={ @short };", SHORTHAND),
                Arguments.of("const a={ @['__proto__']: 1 };", COMPUTED_KEY),
                Arguments.of("const a={ @...other };", SPREAD),
                Arguments.of("const a=[@...other];", SPREAD),
                Arguments.of("const a=[1,@,2];", ELISION),
                Arguments.of("const a=@0xff;", NUMBER_FORM),
                Arguments.of("const a=@0o71;", NUMBER_FORM),
                Arguments.of("const a=@0b11;", NUMBER_FORM),
                Arguments.of("const a=@012;", NUMBER_FORM),
                Arguments.of("const a=@1n;", NUMBER_FORM),
                Arguments.of("const a=@1_000;", NUMBER_FORM),
                Arguments.of("const a=@NaN;", NUMBER_FORM),
                Arguments.of("const a=@Infinity;", NUMBER_FORM),
                Arguments.of("const a=@`${require('fs')}`;", TEMPLATE_SUBSTITUTION),
                Arguments.of("const a=@tag`plain`;", TAGGED_TEMPLATE),
                Arguments.of("const a=@<Node />;", JSX),
                Arguments.of("@<!-- comment\nexport default [];", HTML_COMMENT),
                Arguments.of("@#!/usr/bin/env node\nexport default [];", SHEBANG),
                Arguments.of("export @let a=1;", TOP_LEVEL_STATEMENT),
                Arguments.of("const a=1\n@.toString();", METHOD_CALL),
                Arguments.of("const a={a: null, @'a': 2};", DUPLICATE_KEY),
                Arguments.of("const a={1: 2, @'1': 3};", DUPLICATE_KEY));
    }

    @ParameterizedTest
    @MethodSource("unsupportedForms")
    void rejectsEntireFileAndReportsPrimaryConstructAtMarkedPosition(String marked, JsLiteralParser.Kind kind) {
        assertMarked("const safe = [];\r\n" + marked + "\nconst tail = {};", UNSUPPORTED, kind);
    }

    static Stream<Arguments> malformedForms() {
        return Stream.of(
                Arguments.of("const a=@'open", UNTERMINATED_STRING),
                Arguments.of("const a=1; @/*/", UNTERMINATED_COMMENT),
                Arguments.of("const a='@\\u12';", INVALID_ESCAPE),
                Arguments.of("const a='@\\x1';", INVALID_ESCAPE),
                Arguments.of("const a='@\\u{110000}';", INVALID_ESCAPE),
                Arguments.of("const a='@\\08';", INVALID_ESCAPE),
                Arguments.of("const a=@'\\uD800';", UNPAIRED_SURROGATE),
                Arguments.of("const a = @§;", INVALID_CHARACTER),
                Arguments.of("const a = 1; @\ufeff", INVALID_CHARACTER),
                Arguments.of("const a = [1,@", EXPECTED_TOKEN));
    }

    @ParameterizedTest
    @MethodSource("malformedForms")
    void returnsSyntaxErrorAtMarkedPosition(String marked, JsLiteralParser.Kind kind) {
        assertMarked(marked, SYNTAX_ERROR, kind);
    }

    @Test
    void malformedUtf8ReportsPositionAfterValidPrefix() {
        byte[] prefix = bytes("const a = '中文';\r\n ");
        byte[] input = Arrays.copyOf(prefix, prefix.length + 2);
        input[prefix.length] = (byte) 0xc3;
        input[prefix.length + 1] = 0x28;
        var result = parser.parse(input);
        assertEquals(SYNTAX_ERROR, result.status());
        assertNull(result.tree());
        assertEquals(List.of(new JsLiteralParser.Diagnostic(INVALID_UTF8, 2, 2)), result.diagnostics());
    }

    @Test
    void codeLikeQuotedPayloadRemainsLiteralTextAndTemplatePayloadRejectsTheFile() {
        assertEquals("\"; process.exit(1); //", value("const text = '\"; process.exit(1); //';"));
        assertMarked("const text = @`${require('fs')}`;", UNSUPPORTED, TEMPLATE_SUBSTITUTION);
        assertMarked("@eval('process.exit(1)');", UNSUPPORTED, EXECUTION_API);
        assertMarked("const result = @(()=>{process.exit(1)})();", UNSUPPORTED, PARENTHESES);
    }

    @Test
    void scansEveryProductionSourceInPackageForExecutionAndExternalIoApis() throws IOException {
        Path root = Path.of("src/main/java/com/toeic/content/importing/converter/jsliteral");
        List<String> forbidden = List.of("javax.script", "ScriptEngine", "nashorn", "org.mozilla",
                "org.graalvm", "jdk.jshell", "ProcessBuilder", "Runtime.getRuntime", "Runtime.exec",
                "ClassLoader", "Class.forName",
                "MethodHandles", "java.lang.reflect", "java.net", "java.io.File", "java.nio.file",
                "node:vm", "new Function", "eval(", "require(", "import(");
        try (var paths = Files.walk(root)) {
            var javaFiles = paths.filter(path -> path.toString().endsWith(".java")).toList();
            assertFalse(javaFiles.isEmpty());
            for (Path path : javaFiles) {
                String source = Files.readString(path);
                for (String api : forbidden) {
                    assertFalse(source.contains(api), () -> path.getFileName() + " contains " + api);
                }
            }
        }
    }

    @Test
    void limitsDepthBeforeStackOverflowInLiteralAndUnsupportedSyntax() {
        assertLimit(parser, "const huge = " + "[".repeat(100_000), DEPTH);
        assertLimit(parser, "pushSet(" + "(".repeat(100_000), DEPTH);
        assertEquals(SUPPORTED, parse("export default " + "[".repeat(64) + "]".repeat(64)).status());
    }

    @Test
    void rejectsTenMiBStringAndMillionElementArrayWithinResourceBudget() {
        assertTimeout(Duration.ofSeconds(10), () -> {
            assertLimit(parser, "const huge = '" + "a".repeat(10 * 1024 * 1024) + "';", FILE_SIZE);
            assertLimit(parser, "const huge = [" + "0,".repeat(1_000_000) + "];", CONTAINER_ENTRIES);
        });
    }

    @Test
    void capsNodesDecodedStringAndObjectEntriesAtConfiguredBoundaries() {
        var small = new JsLiteralParser(new JsLiteralParser.Limits(128, 3, 4, 2, 2, 3));
        assertEquals(SUPPORTED, small.parse(bytes("const a = {a:['éé'],b:null};")).status());
        assertLimit(small, "const a=[1,1]; const b=[1];", NODE_COUNT);
        assertLimit(small, "const a='\\u{1f600}x';", STRING_LENGTH);
        assertLimit(small, "const a={a:1,b:2,c:3};", CONTAINER_ENTRIES);
        assertLimit(parser, "const a=" + "1".repeat(257), NUMBER_LENGTH);
    }

    @Test
    void capsStoredDiagnosticsWhileKeepingTotalAndPerKindCounts() {
        var small = new JsLiteralParser(new JsLiteralParser.Limits(128, 3, 10, 10, 5, 2));
        var result = small.parse(bytes("a();\r\nb();\nc();\nwhile(true){}"));
        assertEquals(UNSUPPORTED, result.status());
        assertNull(result.tree());
        assertEquals(List.of(new JsLiteralParser.Diagnostic(CALL, 1, 1),
                new JsLiteralParser.Diagnostic(CALL, 2, 1)), result.diagnostics());
        assertEquals(4, result.totalDiagnostics());
        assertEquals(Map.of(CALL, 3, CONTROL_FLOW, 1), result.counts());
        assertThrows(UnsupportedOperationException.class, result.diagnostics()::clear);
        assertThrows(UnsupportedOperationException.class, result.counts()::clear);
    }

    @Test
    void reportsIndependentUnsupportedEntriesInsideOneStatement() {
        var result = parse("const a = [x, y.z, {value: require('fs'), other: call()}];");
        assertEquals(UNSUPPORTED, result.status());
        assertNull(result.tree());
        assertEquals(List.of(new JsLiteralParser.Diagnostic(REFERENCE, 1, 12),
                new JsLiteralParser.Diagnostic(PROPERTY_ACCESS, 1, 15),
                new JsLiteralParser.Diagnostic(EXECUTION_API, 1, 28),
                new JsLiteralParser.Diagnostic(CALL, 1, 50)), result.diagnostics());
    }

    @Test
    void repeatsReportBytesAndHashesOriginalInputIncludingBom() {
        byte[] input = bytes("\ufeffa();\r\nwhile(true){}");
        var first = parser.parse(input);
        var second = parser.parse(input.clone());
        assertEquals("cd6ebf302e52b96d2df3f84a104d3540f8a7d546cab2c78ef87ba7c1007f6617", first.sha256());
        assertArrayEquals(reportBytes(first), reportBytes(second));
        assertNotEquals(first.sha256(), parse("a();\r\nwhile(true){}").sha256());
    }

    @Test
    void syntheticLiteralFixtureReturnsDataAndProgramFixtureCountsDetectedKinds() throws IOException {
        var literal = parser.parse(fixture("synthetic-literal.js"));
        assertEquals(SUPPORTED, literal.status());
        var rows = assertInstanceOf(List.class, literal.tree().getFirst().value());
        assertEquals("synthetic-1", assertInstanceOf(Map.class, rows.getFirst()).get("id"));

        var program = parser.parse(fixture("synthetic-program.js"));
        assertEquals(UNSUPPORTED, program.status());
        assertNull(program.tree());
        assertEquals(Map.of(CALL, 2, METHOD_CALL, 1, ARROW_FUNCTION, 1, REFERENCE, 1), program.counts());
        assertEquals(List.of(new JsLiteralParser.Diagnostic(CALL, 3, 1),
                new JsLiteralParser.Diagnostic(METHOD_CALL, 4, 19),
                new JsLiteralParser.Diagnostic(ARROW_FUNCTION, 4, 32),
                new JsLiteralParser.Diagnostic(REFERENCE, 5, 30),
                new JsLiteralParser.Diagnostic(CALL, 6, 1)), program.diagnostics());
    }

    @Test
    void deterministicCutInsertAndReplaceFuzzAcrossAtLeastTwoThousandVariants() throws IOException {
        byte[] source = fixture("synthetic-literal.js");
        Random random = new Random(FUZZ_SEED);
        List<JsLiteralParser.Status> statuses = new ArrayList<>();
        assertTimeout(Duration.ofSeconds(15), () -> {
            for (int i = 0; i < 2400; i++) {
                int position = random.nextInt(source.length);
                byte[] variant = switch (i % 3) {
                    case 0 -> Arrays.copyOf(source, position);
                    case 1 -> {
                        byte[] inserted = Arrays.copyOf(source, source.length + 1);
                        System.arraycopy(source, position, inserted, position + 1, source.length - position);
                        inserted[position] = (byte) random.nextInt(256);
                        yield inserted;
                    }
                    default -> {
                        byte[] replaced = source.clone();
                        replaced[position] = (byte) random.nextInt(256);
                        yield replaced;
                    }
                };
                int iteration = i;
                var result = assertDoesNotThrow(() -> parser.parse(variant), () -> "iteration " + iteration);
                statuses.add(result.status());
                assertEquals(result.status() == SUPPORTED, result.tree() != null, "iteration " + iteration);
            }
        });
        assertEquals(2400, statuses.size());
        assertTrue(statuses.containsAll(List.of(SUPPORTED, UNSUPPORTED, SYNTAX_ERROR)));
    }

    private void assertMarked(String marked, JsLiteralParser.Status status, JsLiteralParser.Kind kind) {
        int offset = marked.indexOf('@');
        int line = 1 + (int) marked.substring(0, offset).chars().filter(ch -> ch == '\n').count();
        int column = offset - marked.lastIndexOf('\n', offset);
        var result = parse(marked.substring(0, offset) + marked.substring(offset + 1));
        assertEquals(status, result.status(), () -> result.diagnostics().toString());
        assertNull(result.tree());
        assertEquals(new JsLiteralParser.Diagnostic(kind, line, column), result.diagnostics().getFirst());
    }

    private static void assertLimit(JsLiteralParser parser, String source, JsLiteralParser.Kind kind) {
        var result = parser.parse(bytes(source));
        assertEquals(REJECTED_LIMIT, result.status());
        assertNull(result.tree());
        assertEquals(kind, result.diagnostics().getLast().kind());
    }

    private Object value(String source) {
        var result = parse(source);
        assertEquals(SUPPORTED, result.status(), () -> result.diagnostics().toString());
        return result.tree().getFirst().value();
    }

    private JsLiteralParser.Result parse(String source) {
        return parser.parse(bytes(source));
    }

    private static byte[] bytes(String source) {
        return source.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] fixture(String name) throws IOException {
        try (var input = JsLiteralParserTest.class.getResourceAsStream("/jsliteral/" + name)) {
            assertNotNull(input);
            return input.readAllBytes();
        }
    }

    private static byte[] reportBytes(JsLiteralParser.Result result) {
        return bytes(result.status() + "\n" + result.sha256() + "\n" + result.totalDiagnostics()
                + "\n" + result.counts() + "\n" + result.diagnostics());
    }
}
