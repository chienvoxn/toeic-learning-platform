package com.toeic.content.importing.converter.a1;

import com.toeic.content.importing.converter.a1.A1ReadingConverter.GroupBounds;
import com.toeic.content.importing.converter.a1.A1ReadingConverter.Input;
import com.toeic.content.importing.converter.a1.A1ReadingConverter.Reason;
import com.toeic.content.importing.converter.a1.A1ReadingConverter.Result;
import com.toeic.content.importing.converter.jsliteral.JsLiteralParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.toeic.content.importing.core.Sha256.digest;
import static org.junit.jupiter.api.Assertions.*;

class A1ReadingConverterTest {
    private static final A1ReadingConverter CONVERTER = new A1ReadingConverter();
    private static final String CHOICES = "['alpha','beta','gamma','delta']";
    private static final List<Integer> ORIGINAL = List.of(0, 1, 2, 3);

    @Test
    void atDs03DuplicateIdRejectsLaterOccurrence() throws IOException {
        Result result = fixture();
        assertEquals(1, result.report().rejected().get(Reason.DUPLICATE_ID));
        assertEquals(List.of("_____ synthetic packing"), result.canonical().items().stream()
                .filter(item -> item.sourceItemId().equals("same")).map(A1ReadingConverter.Item::prompt).toList());
        assertTrue(result.canonical().rejected().contains(
                new A1ReadingConverter.Issue("same", Reason.DUPLICATE_ID, "same")));
    }

    @Test
    void atDs04CanonicalDedupeMatchesOriginalAndPermutedChoices() throws IOException {
        Result fixture = fixture();
        assertTrue(fixture.canonical().quarantined().contains(
                new A1ReadingConverter.Issue("same-content", Reason.DUPLICATE_CONTENT, "same")));
        var first = fixture.canonical().items().getFirst();
        String samePermutedOrder = "['gamma','alpha','beta','delta']";
        Result result = convert(row("vector-00", 5, "_____ synthetic invitation", CHOICES, 0, ""),
                row("second", 5, "_____ synthetic invitation", samePermutedOrder, 1, ""));
        assertEquals(first.options(), result.canonical().items().getFirst().options());
        assertEquals(List.of(new A1ReadingConverter.Issue("second", Reason.DUPLICATE_CONTENT, "vector-00")),
                result.canonical().quarantined());
    }

    @Test
    void atDs04CanonicalDedupeNormalizesNfkcWhitespaceAndCorrectOptionText() {
        Result result = convert(row("a", 5, "_____ FULL width", CHOICES, 0, ""),
                row("b", 5, "_____　Ｆｕｌｌ width", "['gamma','beta','ａｌｐｈａ','delta']", 2, ""),
                row("c", 5, "_____ FULL width", CHOICES, 1, ""));
        assertEquals(2, result.report().accepted());
        assertEquals("a", result.canonical().quarantined().getFirst().duplicateOf());
    }

    @Test
    void atDs05NoncontiguousGroupQuarantinesAllMembers() {
        Result result = convert(group("one", 7, "g", "Memo", 0),
                row("solo", 5, "_____ standalone", CHOICES, 0, ""), group("two", 7, "g", "Memo", 1));
        assertEquals(1, result.report().accepted());
        assertGroupFailure(result, Reason.NONCONTIGUOUS_GROUP, 2);
    }

    @Test
    void atDs05GroupSizeUsesConfiguredBounds() {
        String[] rows = {group("one", 7, "g", "Memo", 0), group("two", 7, "g", "Memo", 1)};
        var strict = new A1ReadingConverter(new GroupBounds(4, 4), new GroupBounds(3, 5));
        assertGroupFailure(strict.convert(List.of(input(rows))), Reason.INVALID_GROUP_SIZE, 2);
        assertEquals(2, convert(rows).report().accepted());
        assertGroupFailure(convert(group("one", 6, "g", "Memo", 0)), Reason.INVALID_GROUP_SIZE, 1);
    }

    @Test
    void atDs06RekeysPart6And7WithNormalizedPassageAndOrderedIds() throws IOException {
        Result result = fixture();
        assertEquals(2, result.report().rekeyedGroups());
        var members = result.canonical().items().stream().filter(item -> item.part() == 7).toList();
        assertEquals(List.of("p7-1","p7-2"), members.stream().map(A1ReadingConverter.Item::sourceItemId).toList());
        assertTrue(members.stream().allMatch(item -> item.groupKey().equals("grp-6457c6ddaad1")));
        assertTrue(members.stream().allMatch(item -> item.groupKeyRaw().equals("raw-seven")));
        Result renamed = convert(group("p7-1", 7, "renamed", "shared memo", 0),
                group("p7-2", 7, "renamed", "  SHARED memo ", 1));
        assertEquals("grp-6457c6ddaad1", renamed.canonical().items().getFirst().groupKey());
        assertEquals(1, result.report().quarantinedGroups().get(Reason.INCONSISTENT_GROUP_PASSAGE));
        assertEquals(8, result.report().quarantinedMembers().get(Reason.INCONSISTENT_GROUP_PASSAGE));
        assertEquals(4, result.canonical().items().stream().filter(item -> item.part() == 6).count());
    }

    @Test
    void atDs06MixedPartGroupQuarantinesAllMembers() {
        assertGroupFailure(convert(group("one", 6, "g", "Memo", 0),
                group("two", 7, "g", "Memo", 1)), Reason.MIXED_GROUP_PART, 2);
    }

    @Test
    void atDs06RejectingMemberQuarantinesWholeGroup() {
        Result result = convert(group("one", 7, "g", "Memo", 0), group("two", 7, "g", "Memo", 4));
        assertGroupFailure(result, Reason.INVALID_GROUP_MEMBER, 2);
        assertEquals(1, result.report().rejected().get(Reason.INVALID_ANSWER));
        assertEquals(0, result.report().accepted());
    }

    @Test
    void atDs06DuplicateContentMemberQuarantinesWholeGroup() {
        Result result = convert(group("one", 7, "g", "Memo", 0),
                row("two", 7, "Question one", CHOICES, 0, ",groupId:'g',passage:'Memo'"));
        assertGroupFailure(result, Reason.INVALID_GROUP_MEMBER, 2);
        assertTrue(result.canonical().quarantined().contains(
                new A1ReadingConverter.Issue("two", Reason.DUPLICATE_CONTENT, "one")));
    }

    @Test
    void atDs06UnsafePassageQuarantinesWholeGroup() {
        Result result = convert(group("one", 7, "g", "Memo: choice B", 0),
                group("two", 7, "g", "Memo: choice B", 1));
        assertGroupFailure(result, Reason.INVALID_GROUP_MEMBER, 2);
        assertEquals(2, result.report().quarantinedMembers().get(Reason.UNSAFE_LETTER_REFERENCE));
    }

    @Test
    void atDs09IndependentPythonPermutations() {
        String[] vectors = {"2013","0132","1320","2130","3210","0213","2310","2031",
                "2301","3210","3120","3102","3120","2310","1203","3012",
                "1230","0213","1320","1230","0213","2103","1302","3102"};
        for (int i = 0; i < vectors.length; i++) {
            String id = String.format(java.util.Locale.ROOT, "vector-%02d", i);
            assertEquals(vectors[i].chars().mapToObj(c -> c - '0').toList(), AnswerShuffle.permutation(id), id);
        }
    }

    @Test
    void atDs09RejectionSamplingConsumesOutOfRangeWord() {
        long[] words = {0xffffffffL, 5L, 3L};
        AtomicInteger index = new AtomicInteger();
        assertEquals(2, AnswerShuffle.rand(3, () -> words[index.getAndIncrement()]));
        assertEquals(2, index.get());
        assertEquals(1, AnswerShuffle.rand(2, () -> words[index.getAndIncrement()]));
    }

    @Test
    void atDs09DeterministicBytesAndItemIndependence() throws IOException {
        Result first = fixture();
        Result second = fixture();
        assertArrayEquals(first.canonical().utf8(), second.canonical().utf8());
        assertArrayEquals(first.report().utf8(), second.report().utf8());
        String target = row("only", 5, "_____ target", CHOICES, 2, "");
        Result singleton = convert(target);
        Result withNeighbor = convert(row("neighbor", 5, "_____ neighbor", CHOICES, 2, ""), target);
        assertEquals(singleton.canonical().items().getFirst(), withNeighbor.canonical().items().getLast());
        assertEquals(List.of("shuffle(fy-sha256-v1,v1)"), singleton.canonical().items().getFirst().transform());
    }

    @ParameterizedTest
    @CsvSource({"0,B,alpha", "1,C,beta", "2,A,gamma", "3,D,delta"})
    void atDs10MapsEachZeroBasedAnswerToItsCorrectLetter(int raw, String letter, String text) {
        var item = convert(row("vector-00", 5, "_____ synthetic", CHOICES, raw, "")).canonical().items().getFirst();
        assertEquals(raw, item.correctIndexRaw());
        assertEquals(letter, item.correct());
        assertEquals(text, item.options().get(letter.charAt(0) - 'A'));
    }

    @Test
    void atDs11RewritesAllReferenceFormsKeepingTheReferencedText() throws IOException {
        var item = fixture().canonical().items().getFirst();
        assertEquals("vector-00", item.sourceItemId());
        assertEquals("zh-TW", item.explanationOriginal().lang());
        assertEquals("答案(B); choice C; [A]; D. End", item.explanationOriginal().text());
        assertEquals(List.of("gamma", "alpha", "beta", "delta"), item.options());
        assertEquals("B. C. A. D. A parcel", ChoiceSafety.rewrite("A. B. C. D. A parcel",
                item.permutation(), List.of("alpha", "beta", "gamma", "delta"), item.options()));
        assertEquals("optionB or optionC?", ChoiceSafety.rewrite("optionA or optionB?",
                item.permutation(), List.of("alpha", "beta", "gamma", "delta"), item.options()));
    }

    @Test
    void atDs11VerificationRejectsWrongOptionTextAndConverterQuarantinesPromptReference() {
        assertNull(ChoiceSafety.rewrite("(A)", List.of(2, 0, 1, 3),
                List.of("alpha", "beta", "gamma", "delta"), List.of("gamma", "wrong", "beta", "delta")));
        Result result = convert(row("bad", 5, "_____ (A)", CHOICES, 0, ""),
                row("article", 5, "A parcel _____ yesterday", CHOICES, 0, ",explanation:'A parcel'"));
        assertEquals(Reason.UNSAFE_LETTER_REFERENCE, result.canonical().quarantined().getFirst().reason());
        assertEquals("A parcel", result.canonical().items().getFirst().explanationOriginal().text());
    }

    @Test
    void atDs11UnverifiedPartialExplanationReferenceQuarantines() {
        Result result = convert(row("vector-00", 5, "_____ synthetic", CHOICES, 0,
                ",explanation:'choice A or B.'"));
        assertEquals(0, result.report().accepted());
        assertEquals(Reason.EXPLANATION_REFERENCE_MISMATCH, result.canonical().quarantined().getFirst().reason());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "The answer is B because it fits.|The answer is C because it fits.",
            "The answer was B.|The answer was C.",
            "The choices are B and option D.|The choices are C and option D.",
            "Answer: B|Answer: C",
            "Answer：B|Answer：C",
            "Answer = B|Answer = C",
            "答案是B，符合文意。|答案是C，符合文意。",
            "答案：B|答案：C",
            "Choose option b.|Choose option c."
    })
    void atDs11RewritesReferencesWithConnectorsAndPreservesCase(String original, String rewritten) {
        Result result = convert(row("vector-00", 5, "_____ synthetic", CHOICES, 1,
                ",explanation:'" + original + "'"));
        assertEquals(1, result.report().accepted());
        var item = result.canonical().items().getFirst();
        assertEquals(rewritten, item.explanationOriginal().text());
        assertEquals("C", item.correct());
        assertEquals("beta", item.options().get(2));
    }

    @Test
    void atDs11QuarantinesConnectorReferencesInPromptsAndPassages() {
        Result result = convert(row("prompt-ref", 5, "_____ The answer is C", CHOICES, 1, ""),
                group("one", 7, "g", "答案是B，符合文意。", 1),
                group("two", 7, "g", "答案是B，符合文意。", 0));
        assertEquals(0, result.report().accepted());
        assertEquals(3, result.report().quarantinedMembers().get(Reason.UNSAFE_LETTER_REFERENCE));
        assertEquals(1, result.report().quarantinedGroups().get(Reason.INVALID_GROUP_MEMBER));
        assertEquals(2, result.report().perPart().get(7).quarantined());
    }

    @Test
    void atDs11QuarantinesUnverifiedStandaloneLetterButKeepsIndefiniteArticle() {
        Result result = convert(row("vector-00", 5, "_____ first parcel", CHOICES, 1,
                        ",explanation:'A parcel fits. Select B because it matches.'"),
                row("vector-01", 5, "A parcel _____ delivered", CHOICES, 1,
                        ",explanation:'A parcel was delivered.'"));
        assertEquals(List.of(new A1ReadingConverter.Issue("vector-00", Reason.EXPLANATION_REFERENCE_MISMATCH, null)),
                result.canonical().quarantined());
        assertEquals("A parcel was delivered.", result.canonical().items().getFirst().explanationOriginal().text());
    }

    @Test
    void atDs11QuarantinesUnverifiedStandaloneLetterEvenWhenShuffleIsSkipped() {
        Result result = convert(row("vector-00", 5, "_____ synthetic", "['alpha','beta','gamma','All of the above']",
                1, ",explanation:'Select B.'"));
        assertEquals(0, result.report().accepted());
        assertEquals(Reason.EXPLANATION_REFERENCE_MISMATCH, result.canonical().quarantined().getFirst().reason());
    }

    @Test
    void atDs11PreservesIndefiniteArticleAfterAnswerInExplanation() {
        String explanation = "The answer is a verb because it fits.";
        Result result = convert(row("vector-00", 5, "_____ synthetic", CHOICES, 0,
                ",explanation:'" + explanation + "'"));
        assertEquals(1, result.report().accepted());
        var item = result.canonical().items().getFirst();
        assertNotEquals(ORIGINAL, item.permutation());
        assertEquals(explanation, item.explanationOriginal().text());
    }

    @Test
    void atDs11PreservesIndefiniteArticleAfterChoiceInPromptAndPassage() {
        String sentence = "This is the best choice a manager can make.";
        String prompt = sentence + " It _____ yesterday.";
        Result result = convert(row("vector-00", 5, prompt, CHOICES, 0, ""),
                group("one", 7, "g", sentence, 1), group("two", 7, "g", sentence, 2));
        assertEquals(3, result.report().accepted());
        assertEquals(prompt, result.canonical().items().getFirst().prompt());
        assertEquals(sentence, result.canonical().items().get(1).passage());
        assertTrue(result.canonical().quarantined().isEmpty());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "0|The answer is a.|The answer is b.",
            "0|(a) fits.|(b) fits.",
            "0|[a] fits.|[b] fits.",
            "1|option b|option c",
            "1|Answer: b|Answer: c",
            "0|答案是a。|答案是b。",
            "2|option c because it fits.|option A because it fits."
    })
    void atDs11RewritesUnambiguousLowercaseReferences(int raw, String original, String rewritten) {
        Result result = convert(row("vector-00", 5, "_____ synthetic", CHOICES, raw,
                ",explanation:'" + original + "'"));
        assertEquals(1, result.report().accepted());
        var item = result.canonical().items().getFirst();
        assertEquals(rewritten, item.explanationOriginal().text());
        assertEquals(List.of("alpha", "beta", "gamma", "delta").get(raw),
                item.options().get(item.correct().charAt(0) - 'A'));
    }

    @ParameterizedTest
    @MethodSource("referenceMatrix")
    void atDs11ReferenceMatrixVerifiesChoiceTextOrQuarantines(char original, String explanation, String rewritten) {
        int raw = Character.toUpperCase(original) - 'A';
        Result result = convert(row("vector-04", 5, "_____ synthetic", CHOICES, raw,
                ",explanation:'" + explanation + "'"));
        if (rewritten == null) {
            assertEquals(0, result.report().accepted());
            assertEquals(Reason.EXPLANATION_REFERENCE_MISMATCH, result.canonical().quarantined().getFirst().reason());
        } else {
            assertEquals(1, result.report().accepted());
            var item = result.canonical().items().getFirst();
            assertEquals(List.of(3, 2, 1, 0), item.permutation());
            assertEquals(rewritten, item.explanationOriginal().text());
            assertEquals(List.of("alpha", "beta", "gamma", "delta").get(raw),
                    item.options().get(item.correct().charAt(0) - 'A'));
        }
    }

    private static Stream<Arguments> referenceMatrix() {
        return Stream.of("(%s)", "[%s]", "option %s", "choice %s", "answer is %s",
                        "選項 %s", "答案是%s", "%s.", "%s")
                .flatMap(form -> "ABCDabcd".chars().mapToObj(value -> (char) value)
                        .flatMap(letter -> IntStream.range(0, 4).mapToObj(position -> {
                            char base = Character.isUpperCase(letter) ? 'A' : 'a';
                            char mapped = (char) (base + 3 - (letter - base));
                            String source = matrixPosition(form.formatted(letter), 'D', position);
                            boolean recognized = !form.equals("%s") && (!form.equals("%s.")
                                    || (Character.isUpperCase(letter) && position != 3));
                            String expected = recognized ? matrixPosition(form.formatted(mapped), 'A', position) : null;
                            return Arguments.of(letter, source, expected);
                        })));
    }

    private static String matrixPosition(String reference, char anchor, int position) {
        return switch (position) {
            case 0 -> reference + "; continue.";
            case 1 -> "Read this; " + reference + "; continue.";
            case 2 -> "Read this; " + reference;
            case 3 -> "[" + anchor + "] and " + reference + ".";
            default -> throw new IllegalArgumentException("Unexpected test position");
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Choose options b and c.", "options B, C and D", "answer: b or c", "A and B",
            "選項 b 和 c", "選項b和c", "選項b與c", "選項bとc", "選項b、c",
            "option b,c", "option b/c", "option b&c", "option b c", "option b and a."
    })
    void atDs11UnverifiedConnectedReferencesQuarantineInAllFields(String text) {
        Result explanation = convert(row("vector-04", 5, "_____ synthetic", CHOICES, 1,
                ",explanation:'" + text + "'"));
        assertEquals(0, explanation.report().accepted());
        assertEquals(Reason.EXPLANATION_REFERENCE_MISMATCH, explanation.canonical().quarantined().getFirst().reason());

        Result promptAndPassage = convert(row("vector-04", 5, "_____ " + text, CHOICES, 1, ""),
                group("one", 7, "g", text, 1), group("two", 7, "g", text, 2));
        assertEquals(0, promptAndPassage.report().accepted());
        assertEquals(3, promptAndPassage.report().quarantinedMembers().get(Reason.UNSAFE_LETTER_REFERENCE));
    }

    @Test
    void atDs11BothBracketedChoicesInListAreRewritten() {
        Result result = convert(row("vector-04", 5, "_____ synthetic", CHOICES, 0,
                ",explanation:'(a) and (b)'"));
        assertEquals(1, result.report().accepted());
        var item = result.canonical().items().getFirst();
        assertEquals("(d) and (c)", item.explanationOriginal().text());
        assertEquals("alpha", item.options().get(3));
        assertEquals("beta", item.options().get(2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"All of the above","None of the above","Both of the above","Both A and B",
            "A and B","A, B","see ABOVE","see below"})
    void atDs12CrossReferenceSkipsAndPreservesOrder(String option) {
        assertSkipped("['alpha','beta','gamma','" + option + "']", "CROSS_REFERENCE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"['2021','2022','2023','2024']","['8','6','4','2']",
            "['2021-01-01','2021-02-01','2021-03-01','2021-04-01']",
            "['31/01/2021','28/02/2021','31/03/2021','30/04/2021']",
            "['Jan 31, 2021','Feb 28, 2021','Mar 31, 2021','Apr 30, 2021']",
            "['11th','12th','13th','14th']","['alpha','first','gamma','delta']",
            "['alpha','former','gamma','delta']"})
    void atDs12OrderDependentChoicesSkipAndPreserveOrder(String choices) {
        assertSkipped(choices, "ORDER_DEPENDENT");
    }

    @Test
    void atDs12UncertainSemanticsSkipsAndPreservesOrder() {
        assertSkipped("['alpha','beta','gamma','the next option']", "SEMANTICS_UNCERTAIN");
    }

    @Test
    void atDs13CountsAndChecksumsWithoutAnswersOrPaths() throws IOException {
        Result fixture = fixture();
        var report = fixture.report();
        assertEquals(23, report.read());
        assertEquals(10, report.accepted());
        assertEquals(2, report.duplicates());
        assertEquals(1, report.deferred().get(Reason.OUTSIDE_READING_MVP));
        assertEquals(10, report.missingExplanationVi());
        assertEquals(10, report.missingExplanationEn());
        assertEquals(Map.of("A", 3, "B", 3, "C", 1, "D", 3), report.before());
        assertEquals(10, report.after().values().stream().mapToInt(Integer::intValue).sum());
        assertNotEquals(report.before(), report.after());
        assertEquals(digest(new ByteArrayInputStream(fixture.canonical().utf8())).sha256(), report.outputSha256());
        assertEquals(digest(new ByteArrayInputStream(resource("reading.js"))).sha256(), report.inputSha256().getFirst());
        assertEquals(JsLiteralParser.Status.UNSUPPORTED, report.unsupportedFiles().getFirst().status());
        assertEquals(1, report.unsupportedFiles().getFirst().inputIndex());
        assertEquals(1, report.perPart().get(2).deferred());
        assertEquals(8, report.perPart().get(6).quarantined());

        Result guarded = convert(row("safe-id", 5, "_____ SECRETANSWER-xyz",
                "['alpha','SECRETANSWER-xyz','gamma','delta']", 1, ",explanation:'SECRETANSWER-xyz'"));
        String reportJson = new String(guarded.report().utf8(), StandardCharsets.UTF_8);
        assertFalse(reportJson.contains("SECRETANSWER-xyz"));
        assertFalse(reportJson.contains("safe-id"));
        assertFalse(reportJson.contains("reading.js"));
        assertFalse(reportJson.contains("correctIndexRaw"));
    }

    @Test
    void atDs13PostShuffleDistributionIsBroadlyUniformWithoutForcingExactQuotas() {
        String[] rows = IntStream.range(0, 1600)
                .mapToObj(i -> row("uniform-" + i, 5, "_____ prompt " + i, CHOICES, 0, ""))
                .toArray(String[]::new);
        var report = convert(rows).report();
        assertEquals(Map.of("A", 1600, "B", 0, "C", 0, "D", 0), report.before());
        assertTrue(report.after().values().stream().allMatch(value -> value > 330 && value < 470));
    }

    @Test
    void defersAllListeningPartsBeforeReadingValidation() {
        Result result = convert("{part:1}", "{part:2,choices:['a','b','c']}", "{part:3}", "{part:4}");
        assertEquals(4, result.report().deferred().get(Reason.OUTSIDE_READING_MVP));
        assertTrue(result.canonical().quarantined().isEmpty());
        assertTrue(result.canonical().rejected().isEmpty());
    }

    @Test
    void malformedRowsReturnSafeRejections() {
        Result result = convert("null", "{}", "{id:'invalid/path',part:5}",
                "{id:'part',part:'5'}", row("short", 5, "_____ prompt", "['alpha',null]", 1, ""),
                row("long", 5, "_____ " + "x".repeat(2001), CHOICES, 1, ""),
                row("blank", 5, "Missing blank", CHOICES, 1, ""),
                "{id:'null-answer',part:5,question:'_____ prompt',choices:" + CHOICES + ",answer:null}",
                row("private", 5, "_____ no leak", CHOICES, 0, ",explanation:{text:'SECRETANSWER-xyz'}"));
        assertEquals(9, result.canonical().rejected().size());
        assertEquals(1, result.report().rejected().get(Reason.INVALID_RECORD));
        assertEquals(2, result.report().rejected().get(Reason.INVALID_ID));
        assertEquals(1, result.report().rejected().get(Reason.INVALID_PART));
        assertEquals(1, result.report().rejected().get(Reason.INVALID_OPTIONS));
        assertEquals(1, result.report().rejected().get(Reason.INVALID_PROMPT));
        assertEquals(1, result.report().rejected().get(Reason.MISSING_PART5_BLANK));
        assertEquals(1, result.report().rejected().get(Reason.INVALID_ANSWER));
        assertEquals(1, result.report().rejected().get(Reason.INVALID_EXPLANATION));
        assertFalse(result.report().toString().contains("SECRETANSWER-xyz"));
        assertFalse(result.canonical().rejected().toString().contains("invalid/path"));
    }

    private static void assertSkipped(String choices, String reason) {
        Result result = convert(row("vector-00", 5, "_____ skip", choices, 2, ",explanation:'choice C'"));
        var item = result.canonical().items().getFirst();
        assertEquals(ORIGINAL, item.permutation());
        assertEquals(Arrays.asList(choices.substring(2, choices.length() - 2).split("','")), item.options());
        assertEquals("C", item.correct());
        assertEquals("choice C", item.explanationOriginal().text());
        assertEquals(List.of("shuffle:skipped(" + reason + ")"), item.transform());
        assertEquals(Map.of(reason, 1), result.report().skippedShuffle());
    }

    private static void assertGroupFailure(Result result, Reason reason, int count) {
        assertEquals(1, result.report().quarantinedGroups().get(reason));
        assertEquals(count, result.canonical().quarantined().size());
        assertEquals(count, result.report().perPart().values().stream().mapToInt(
                A1ReadingConverter.PartCounts::quarantined).sum());
    }

    private static String row(String id, int part, String prompt, String choices, int answer, String extra) {
        return "{id:'" + id + "',part:" + part + ",question:'" + prompt + "',choices:" + choices
                + ",answer:" + answer + extra + "}";
    }

    private static String group(String id, int part, String group, String passage, int answer) {
        return row(id, part, "Question " + id, CHOICES, answer, ",groupId:'" + group + "',passage:'" + passage + "'");
    }

    private static Result convert(String... rows) {
        return CONVERTER.convert(List.of(input(rows)));
    }

    private static Input input(String... rows) {
        return new Input(("const questions = [" + String.join(",", rows) + "];").getBytes(StandardCharsets.UTF_8));
    }

    private static Result fixture() throws IOException {
        return CONVERTER.convert(List.of(new Input(resource("reading.js")), new Input(resource("unsupported.js"))));
    }

    private static byte[] resource(String name) throws IOException {
        try (var stream = A1ReadingConverterTest.class.getResourceAsStream("/converter/a1/" + name)) {
            return java.util.Objects.requireNonNull(stream).readAllBytes();
        }
    }
}
