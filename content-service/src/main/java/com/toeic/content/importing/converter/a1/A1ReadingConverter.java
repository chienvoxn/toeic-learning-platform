package com.toeic.content.importing.converter.a1;

import com.toeic.content.importing.converter.jsliteral.JsLiteralParser;
import com.toeic.content.importing.core.Sha256;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

public final class A1ReadingConverter {
    public static final String VERSION = "a1-reading/v1";
    private static final A1FieldMap FIELDS = new A1FieldMap("id", "part", "groupId", "question",
            "choices", "answer", "passage", "explanation", "tags", "sourceNote");
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._:-]{1,120}");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern UNSAFE_CONTROL = Pattern.compile("[\\p{Cc}&&[^\\s]]",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final List<Integer> ORIGINAL_ORDER = List.of(0, 1, 2, 3);
    private static final List<String> LETTERS = List.of("A", "B", "C", "D");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    private record A1FieldMap(String id, String part, String group, String prompt, String options,
                              String answer, String passage, String explanation, String tags, String sourceNote) {}

    public record GroupBounds(int min, int max) {
        public GroupBounds {
            if (min < 1 || max < min) {
                throw new IllegalArgumentException("Invalid group bounds");
            }
        }

        boolean includes(int size) {
            return min <= size && size <= max;
        }
    }

    /** The list position identifies the source file in the report. */
    public record Input(byte[] bytes) {
        public Input {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public enum Reason {
        OUTSIDE_READING_MVP, INVALID_RECORD, INVALID_ID, INVALID_PART, INVALID_PROMPT,
        MISSING_PART5_BLANK, INVALID_OPTIONS, INVALID_ANSWER, INVALID_PASSAGE,
        INVALID_EXPLANATION, INVALID_METADATA, DUPLICATE_ID, DUPLICATE_CONTENT,
        UNSAFE_LETTER_REFERENCE, EXPLANATION_REFERENCE_MISMATCH, MISSING_GROUP_ID,
        MIXED_GROUP_PART, INCONSISTENT_GROUP_PASSAGE, NONCONTIGUOUS_GROUP,
        INVALID_GROUP_SIZE, INVALID_GROUP_MEMBER
    }

    public record Issue(String sourceItemId, Reason reason, String duplicateOf) {}
    public record Explanation(String lang, String text) {}

    public record Item(String sourceItemId, int part, String groupKeyRaw, String groupKey,
                       String prompt, List<String> options, int correctIndexRaw, String correct,
                       String passage, Explanation explanationOriginal, List<String> tags,
                       String sourceNote, List<String> transform, List<Integer> permutation) {
        public Item {
            options = List.copyOf(options);
            tags = List.copyOf(tags);
            transform = List.copyOf(transform);
            permutation = List.copyOf(permutation);
        }
    }

    public record Canonical(String schemaVersion, String source, List<Item> items,
                            List<Issue> rejected, List<Issue> quarantined, List<Issue> deferred) {
        public Canonical {
            items = List.copyOf(items);
            rejected = List.copyOf(rejected);
            quarantined = List.copyOf(quarantined);
            deferred = List.copyOf(deferred);
        }

        public byte[] utf8() {
            return JSON.writeValueAsBytes(this);
        }
    }

    public record FileDiagnostic(int inputIndex, JsLiteralParser.Status status,
                                 Map<JsLiteralParser.Kind, Integer> counts, int totalDiagnostics) {
        public FileDiagnostic {
            counts = Map.copyOf(counts);
        }
    }
    public record ShuffleVersion(String algorithm, String seedVersion) {}
    public record PartCounts(int read, int accepted, int rejected, int quarantined, int deferred) {}

    /** Distributions use the same cohort of accepted items, including skipped items, in both columns. */
    public record Report(String converterVersion, ShuffleVersion shuffle, int read, int accepted,
                         Map<Reason, Integer> rejected, Map<Reason, Integer> quarantinedMembers,
                         Map<Reason, Integer> quarantinedGroups, Map<Reason, Integer> deferred,
                         Map<Integer, PartCounts> perPart, int duplicates, int rekeyedGroups, int shuffled,
                         Map<String, Integer> skippedShuffle, Map<String, Integer> before,
                         Map<String, Integer> after, int missingExplanationVi, int missingExplanationEn,
                         List<FileDiagnostic> unsupportedFiles, List<String> inputSha256, String outputSha256) {
        public Report {
            rejected = Map.copyOf(rejected);
            quarantinedMembers = Map.copyOf(quarantinedMembers);
            quarantinedGroups = Map.copyOf(quarantinedGroups);
            deferred = Map.copyOf(deferred);
            perPart = Map.copyOf(perPart);
            skippedShuffle = Map.copyOf(skippedShuffle);
            before = Map.copyOf(before);
            after = Map.copyOf(after);
            unsupportedFiles = List.copyOf(unsupportedFiles);
            inputSha256 = List.copyOf(inputSha256);
        }

        public byte[] utf8() {
            return JSON.writeValueAsBytes(this);
        }
    }
    public record Result(Canonical canonical, Report report) {}

    private final GroupBounds part6;
    private final GroupBounds part7;

    public A1ReadingConverter() {
        this(new GroupBounds(4, 4), new GroupBounds(2, 5));
    }

    public A1ReadingConverter(GroupBounds part6, GroupBounds part7) {
        this.part6 = java.util.Objects.requireNonNull(part6);
        this.part7 = java.util.Objects.requireNonNull(part7);
    }

    public Result convert(List<Input> inputs) {
        List<Row> rows = new ArrayList<>();
        List<FileDiagnostic> unsupported = new ArrayList<>();
        List<String> inputHashes = new ArrayList<>();
        JsLiteralParser parser = new JsLiteralParser();
        for (int index = 0; index < inputs.size(); index++) {
            JsLiteralParser.Result result = parser.parse(inputs.get(index).bytes());
            inputHashes.add(result.sha256());
            if (result.status() != JsLiteralParser.Status.SUPPORTED) {
                unsupported.add(new FileDiagnostic(index, result.status(), result.counts(), result.totalDiagnostics()));
                continue;
            }
            for (JsLiteralParser.Statement statement : result.tree()) {
                if (statement.value() instanceof List<?> records) {
                    for (Object value : records) {
                        rows.add(new Row(rows.size(), value));
                    }
                }
            }
        }
        Map<String, Row> ids = new HashMap<>();
        Map<String, Row> content = new HashMap<>();
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        for (Row row : rows) {
            prepare(row, ids, content);
            if (!row.deferred() && row.part != 5 && row.group != null) {
                groups.computeIfAbsent(row.group, key -> new ArrayList<>()).add(row);
            }
        }

        Map<Reason, Integer> groupFailures = new TreeMap<>();
        int rekeyed = 0;
        for (List<Row> members : groups.values()) {
            Reason failure = groupFailure(members);
            if (failure != null) {
                increment(groupFailures, failure);
                for (Row member : members) {
                    member.groupFailure = failure;
                }
            } else {
                String joinedIds = String.join(",", members.stream().map(row -> row.id).toList());
                String key = "grp-" + hash(norm(members.getFirst().passage) + "|" + joinedIds).substring(0, 12);
                for (Row member : members) {
                    member.groupKey = key;
                }
                rekeyed++;
            }
        }
        return assemble(rows, groupFailures, rekeyed, unsupported, inputHashes);
    }

    private static void prepare(Row row, Map<String, Row> ids, Map<String, Row> content) {
        if (row.deferred()) {
            return;
        }
        Row duplicate = row.id == null ? null : ids.putIfAbsent(row.id, row);
        if (duplicate != null) {
            row.rejection = Reason.DUPLICATE_ID;
            row.duplicateOf = duplicate.id;
            return;
        }
        row.rejection = row.validate();
        if (row.rejection != null) {
            return;
        }
        String sortedOptions = String.join("\u0002", row.options.stream().map(A1ReadingConverter::norm).sorted().toList());
        String key = hash(norm(row.prompt) + "\u0001" + norm(row.passage) + "\u0001" + sortedOptions
                + "\u0001" + norm(row.options.get(row.answer)));
        duplicate = content.putIfAbsent(key, row);
        if (duplicate != null) {
            row.quarantine = Reason.DUPLICATE_CONTENT;
            row.duplicateOf = duplicate.id;
            return;
        }
        if (ChoiceSafety.hasReference(row.prompt) || ChoiceSafety.hasReference(row.rawPassage)) {
            row.quarantine = Reason.UNSAFE_LETTER_REFERENCE;
            return;
        }
        row.skip = ChoiceSafety.skip(row.options);
        row.order = row.skip == null ? AnswerShuffle.permutation(row.id) : ORIGINAL_ORDER;
        row.shuffledOptions = row.order.stream().map(row.options::get).toList();
        if (row.explanation != null) {
            String rewritten = ChoiceSafety.rewrite(row.explanation, row.order, row.options, row.shuffledOptions);
            if (rewritten == null) {
                row.quarantine = Reason.EXPLANATION_REFERENCE_MISMATCH;
            } else {
                row.rewritten = new Explanation("zh-TW", rewritten);
            }
        }
    }

    private Reason groupFailure(List<Row> members) {
        Row first = members.getFirst();
        if (members.stream().anyMatch(row -> row.part != first.part)) {
            return Reason.MIXED_GROUP_PART;
        }
        if (members.stream().anyMatch(row -> row.rejection != null || row.quarantine != null)) {
            return Reason.INVALID_GROUP_MEMBER;
        }
        String passage = norm(first.passage);
        if (passage.isEmpty() || members.stream().anyMatch(row -> !norm(row.passage).equals(passage))) {
            return Reason.INCONSISTENT_GROUP_PASSAGE;
        }
        if (members.getLast().position - first.position + 1 != members.size()) {
            return Reason.NONCONTIGUOUS_GROUP;
        }
        return (first.part == 6 ? part6 : part7).includes(members.size()) ? null : Reason.INVALID_GROUP_SIZE;
    }

    private static Result assemble(List<Row> rows, Map<Reason, Integer> groupFailures, int rekeyed,
                                   List<FileDiagnostic> unsupported, List<String> inputHashes) {
        List<Item> items = new ArrayList<>();
        List<Issue> rejected = new ArrayList<>();
        List<Issue> quarantined = new ArrayList<>();
        List<Issue> deferred = new ArrayList<>();
        Map<Integer, PartCounts> parts = new TreeMap<>();
        Map<String, Integer> skipped = new TreeMap<>();
        Map<String, Integer> before = answerCounts();
        Map<String, Integer> after = answerCounts();
        int duplicates = 0;
        int shuffled = 0;
        for (Row row : rows) {
            PartCounts counts = parts.getOrDefault(row.part, new PartCounts(0, 0, 0, 0, 0));
            int acceptedCount = 0, rejectedCount = 0, quarantineCount = 0, deferredCount = 0;
            if (row.duplicateOf != null) {
                duplicates++;
            }
            // Group quarantine is independent of individual issues. Count each row once in perPart.
            if (row.rejection != null) {
                rejected.add(row.issue(row.rejection));
            }
            if (row.deferred()) {
                deferred.add(row.issue(Reason.OUTSIDE_READING_MVP));
                deferredCount++;
            } else if (row.groupFailure != null || row.quarantine != null) {
                quarantined.add(row.issue(row.quarantine == null ? row.groupFailure : row.quarantine));
                quarantineCount++;
            } else if (row.rejection != null) {
                rejectedCount++;
            } else {
                Item item = row.item();
                items.add(item);
                acceptedCount++;
                increment(before, LETTERS.get(row.answer));
                increment(after, item.correct());
                if (row.skip == null) {
                    shuffled++;
                } else {
                    increment(skipped, row.skip.name());
                }
            }
            parts.put(row.part, new PartCounts(counts.read() + 1, counts.accepted() + acceptedCount,
                    counts.rejected() + rejectedCount, counts.quarantined() + quarantineCount,
                    counts.deferred() + deferredCount));
        }
        Canonical canonical = new Canonical("canonical-exam/v1", "A1", items, rejected, quarantined, deferred);
        Report report = new Report(VERSION, new ShuffleVersion(AnswerShuffle.ALGORITHM, AnswerShuffle.SEED_VERSION),
                rows.size(), items.size(), reasons(rejected), reasons(quarantined), groupFailures,
                reasons(deferred), parts, duplicates, rekeyed, shuffled, skipped, before, after,
                items.size(), items.size(), unsupported, inputHashes, hash(canonical.utf8()));
        return new Result(canonical, report);
    }

    private static Map<String, Integer> answerCounts() {
        Map<String, Integer> counts = new TreeMap<>();
        LETTERS.forEach(letter -> counts.put(letter, 0));
        return counts;
    }

    private static Map<Reason, Integer> reasons(List<Issue> issues) {
        Map<Reason, Integer> counts = new TreeMap<>();
        issues.forEach(issue -> increment(counts, issue.reason()));
        return counts;
    }

    private static <K> void increment(Map<K, Integer> counts, K key) {
        counts.merge(key, 1, Integer::sum);
    }

    static String norm(String text) {
        if (text == null) {
            return "";
        }
        String lower = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return WHITESPACE.matcher(lower).replaceAll(" ").trim();
    }

    private static String hash(String text) {
        return hash(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(byte[] bytes) {
        try {
            return Sha256.digest(new ByteArrayInputStream(bytes)).sha256();
        } catch (IOException impossible) {
            throw new IllegalStateException("In-memory digest failed");
        }
    }

    private static int integer(Object value) {
        if (value instanceof BigDecimal number && number.compareTo(BigDecimal.ZERO) >= 0
                && number.compareTo(BigDecimal.valueOf(7)) <= 0) {
            try {
                return number.intValueExact();
            } catch (ArithmeticException invalid) {
                return -1;
            }
        }
        return -1;
    }

    private static String checkedText(Object value, int maxLength) {
        if (value instanceof String text && text.length() <= maxLength
                && !norm(text).isEmpty() && !UNSAFE_CONTROL.matcher(text).find()) {
            return text;
        }
        return null;
    }

    private static List<String> strings(Object value, int maxCount, int maxLength) {
        if (!(value instanceof List<?> source) || source.size() > maxCount) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (Object element : source) {
            String text = checkedText(element, maxLength);
            if (text == null) {
                return null;
            }
            values.add(text);
        }
        return List.copyOf(values);
    }

    private static final class Row {
        final int position;
        final Map<?, ?> fields;
        final String id;
        final int part;
        final String group;
        String prompt;
        List<String> options;
        int answer;
        String passage;
        String rawPassage;
        String explanation;
        List<String> tags;
        String sourceNote;
        Reason rejection;
        Reason quarantine;
        Reason groupFailure;
        String duplicateOf;
        String groupKey;
        ChoiceSafety.Skip skip;
        List<Integer> order;
        List<String> shuffledOptions;
        Explanation rewritten;

        Row(int position, Object value) {
            this.position = position;
            fields = value instanceof Map<?, ?> map ? map : null;
            Map<?, ?> data = fields == null ? Collections.emptyMap() : fields;
            id = data.get(FIELDS.id()) instanceof String text && text.length() <= 120
                    && SAFE_ID.matcher(text).matches() ? text : null;
            part = integer(data.get(FIELDS.part()));
            group = checkedText(data.get(FIELDS.group()), 255);
        }

        boolean deferred() {
            return part >= 1 && part <= 4;
        }

        Reason validate() {
            if (fields == null) return Reason.INVALID_RECORD;
            if (id == null) return Reason.INVALID_ID;
            if (part < 5 || part > 7) return Reason.INVALID_PART;
            prompt = checkedText(fields.get(FIELDS.prompt()), 2000);
            if (prompt == null) return Reason.INVALID_PROMPT;
            if (part == 5 && !prompt.contains("_____")) return Reason.MISSING_PART5_BLANK;
            options = strings(fields.get(FIELDS.options()), 4, 255);
            if (options == null || options.size() != 4) return Reason.INVALID_OPTIONS;
            answer = integer(fields.get(FIELDS.answer()));
            if (answer < 0 || answer >= options.size()) return Reason.INVALID_ANSWER;
            rawPassage = checkedText(fields.get(FIELDS.passage()), 20000);
            if (fields.get(FIELDS.passage()) != null && rawPassage == null) return Reason.INVALID_PASSAGE;
            passage = part == 5 ? null : rawPassage;
            if (part != 5 && passage == null) return Reason.INVALID_PASSAGE;
            if (part != 5 && group == null) return Reason.MISSING_GROUP_ID;
            Object original = fields.get(FIELDS.explanation());
            explanation = checkedText(original, 20000);
            if (original != null && explanation == null) return Reason.INVALID_EXPLANATION;
            Object sourceTags = fields.get(FIELDS.tags());
            tags = sourceTags == null ? List.of() : strings(sourceTags, 100, 255);
            Object note = fields.get(FIELDS.sourceNote());
            sourceNote = checkedText(note, 2000);
            if (tags == null || (note != null && sourceNote == null)) return Reason.INVALID_METADATA;
            return null;
        }

        Issue issue(Reason reason) {
            return new Issue(id, reason, duplicateOf);
        }

        Item item() {
            String transform = skip == null ? "shuffle(fy-sha256-v1,v1)" : "shuffle:skipped(" + skip + ")";
            return new Item(id, part, part == 5 ? null : group, groupKey, prompt, shuffledOptions,
                    answer, LETTERS.get(order.indexOf(answer)), passage, rewritten, tags, sourceNote,
                    List.of(transform), order);
        }
    }
}
