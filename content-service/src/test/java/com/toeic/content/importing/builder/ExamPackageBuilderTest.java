package com.toeic.content.importing.builder;

import com.toeic.content.importing.converter.a1.A1ReadingConverter;
import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import com.toeic.content.importing.examschema.ExamValidationErrorCode;
import com.toeic.content.importing.examschema.ExamValidationLimits;
import com.toeic.content.importing.examschema.ExamValidationReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ExamPackageBuilderTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final byte[] LICENSE_BYTES = "MIT License\nCopyright (c) 2026 TOEIC\n"
            .getBytes(StandardCharsets.UTF_8);
    private static final ExamPackageBuilder.SourceInfo SOURCE =
            new ExamPackageBuilder.SourceInfo("synthetic-a1", "rev-1", "2026-12-03T00:00:00Z", "https://example.test");

    private static final String SYNTHETIC_JS = """
            const questions = [
              {
                id: "p5-1",
                part: 5,
                question: "She _____ to the office every morning.",
                choices: ["go", "goes", "going", "gone"],
                answer: 1,
                explanation: "SECRET_ZH_EXPLANATION_DO_NOT_LEAK_P5"
              },
              {
                id: "p6-1",
                part: 6,
                groupId: "g6a",
                passage: "Dear Team, please review the [1] schedule and [2] budget.",
                question: "Blank [1]",
                choices: ["updated", "update", "updating", "updates"],
                answer: 0,
                explanation: "SECRET_ZH_EXPLANATION_DO_NOT_LEAK_P6_1"
              },
              {
                id: "p6-2",
                part: 6,
                groupId: "g6a",
                passage: "Dear Team, please review the [1] schedule and [2] budget.",
                question: "Blank [2]",
                choices: ["annual", "annually", "annuals", "annuity"],
                answer: 0,
                explanation: "SECRET_ZH_EXPLANATION_DO_NOT_LEAK_P6_2"
              }
            ];
            """;

    private List<A1ReadingConverter.Item> convertSynthetic() {
        A1ReadingConverter converter = new A1ReadingConverter();
        A1ReadingConverter.Result result = converter.convert(
                List.of(new A1ReadingConverter.Input(SYNTHETIC_JS.getBytes(StandardCharsets.UTF_8))));
        assertFalse(result.canonical().items().isEmpty());
        return result.canonical().items();
    }

    @Test
    void buildProducesValidDeterministicArchiveWithMatchingManifestHashes(@TempDir Path tempDir) throws Exception {
        List<A1ReadingConverter.Item> items = convertSynthetic();
        ExamPackageBuilder builder = new ExamPackageBuilder();
        ExamPackageBuilder.BuildRequest req = new ExamPackageBuilder.BuildRequest(
                items, SOURCE, LICENSE_BYTES, ExamPackageBuilder.QuizConfig.defaults(), null);

        ExamPackageBuilder.BuildResult first = builder.build(req);
        ExamPackageBuilder.BuildResult second = builder.build(req);

        assertArrayEquals(first.zipBytes(), second.zipBytes(), "ZIP bytes must be deterministic");
        assertEquals(first.zipSha256(), second.zipSha256(), "ZIP SHA-256 must be deterministic");
        assertTrue(first.validationReport().valid());
        assertTrue(first.validationReport().issues().stream()
                .anyMatch(w -> w.code() == ExamValidationErrorCode.ITEM_EXPLANATION_MISSING));

        Path zipPath = tempDir.resolve("out.zip");
        Files.write(zipPath, first.zipBytes());

        SafeZipReader reader = new SafeZipReader(SafeZipReader.DEFAULT_LIMITS);
        List<String> entryOrder = new ArrayList<>();
        Map<String, byte[]> extracted = new LinkedHashMap<>();
        reader.read(zipPath, (name, contents) -> {
            entryOrder.add(name);
            extracted.put(name, contents.readAllBytes());
        });

        assertEquals("manifest.json", entryOrder.get(0));
        assertEquals("questions.json", entryOrder.get(1));
        assertEquals("answer-key.json", entryOrder.get(2));
        assertEquals("LICENSE.txt", entryOrder.get(entryOrder.size() - 1));

        JsonNode manifest = MAPPER.readTree(extracted.get("manifest.json"));
        assertEquals(1, manifest.get("schemaVersion").asInt());
        assertEquals("EXAM", manifest.get("kind").asText());
        for (JsonNode fileNode : manifest.get("files")) {
            String path = fileNode.get("path").asText();
            byte[] data = extracted.get(path);
            assertNotNull(data, "Missing file in ZIP: " + path);
            assertEquals(data.length, fileNode.get("bytes").asLong());
            String actualSha = Sha256.digest(new ByteArrayInputStream(data)).sha256();
            assertEquals(actualSha, fileNode.get("sha256").asText());
        }

        ExamValidationReport roundtrip = new ExamPackageValidator().validate(extracted, ExamValidationLimits.defaults());
        assertTrue(roundtrip.valid());
    }

    @Test
    void neverLeaksOriginalZhExplanationIntoPackage() {
        List<A1ReadingConverter.Item> items = convertSynthetic();
        ExamPackageBuilder builder = new ExamPackageBuilder();
        ExamPackageBuilder.BuildResult result = builder.build(new ExamPackageBuilder.BuildRequest(
                items, SOURCE, LICENSE_BYTES, ExamPackageBuilder.QuizConfig.defaults(), null));

        for (Map.Entry<String, byte[]> entry : result.files().entrySet()) {
            String text = new String(entry.getValue(), StandardCharsets.UTF_8);
            assertFalse(text.contains("SECRET_ZH_EXPLANATION_DO_NOT_LEAK"),
                    "Leaked original explanation into " + entry.getKey());
        }
    }

    @Test
    void part6GroupIsNeverSplitAcrossQuizzes() throws Exception {
        List<A1ReadingConverter.Item> group1 = List.of(
                item("g1-1", 6, "g1", "Passage 1"),
                item("g1-2", 6, "g1", "Passage 1")
        );
        List<A1ReadingConverter.Item> group2 = List.of(
                item("g2-1", 6, "g2", "Passage 2"),
                item("g2-2", 6, "g2", "Passage 2")
        );
        List<A1ReadingConverter.Item> all = new ArrayList<>();
        all.addAll(group1);
        all.addAll(group2);

        ExamPackageBuilder.QuizConfig config = new ExamPackageBuilder.QuizConfig("q", "Title", false, 3);
        ExamPackageBuilder.BuildResult result = new ExamPackageBuilder().build(
                new ExamPackageBuilder.BuildRequest(all, SOURCE, LICENSE_BYTES, config, null));

        JsonNode manifest = MAPPER.readTree(result.files().get("manifest.json"));
        assertEquals(2, manifest.get("quizzes").size());
        assertEquals(2, manifest.get("quizzes").get(0).get("questionCount").asInt());
        assertEquals(2, manifest.get("quizzes").get(1).get("questionCount").asInt());
    }

    @Test
    void rejectsPackageExceeding20MiBLimit() {
        byte[] hugeLicense = new byte[22 * 1024 * 1024];
        int seed = 42;
        for (int i = 0; i < hugeLicense.length; i++) {
            seed = seed * 1103515245 + 12345;
            hugeLicense[i] = (byte) (seed >>> 16);
        }

        ExamPackageBuilder builder = new ExamPackageBuilder();
        ExamPackageBuildException ex = assertThrows(ExamPackageBuildException.class, () ->
                builder.build(new ExamPackageBuilder.BuildRequest(
                        List.of(item("ok-1", 5, null, null)),
                        SOURCE, hugeLicense, ExamPackageBuilder.QuizConfig.defaults(), null)));
        assertTrue(ex.getMessage().contains("exceeds maximum size"));
    }

    @Test
    void rejectsInvalidItemsViaSelfVerification() {
        A1ReadingConverter.Item invalid = new A1ReadingConverter.Item(
                "bad-1", 5, null, null, "", List.of("a", "b", "c", "d"),
                0, "A", null, null, List.of(), null, List.of(), List.of(0, 1, 2, 3));
        ExamPackageBuilder builder = new ExamPackageBuilder();
        ExamPackageBuildException ex = assertThrows(ExamPackageBuildException.class, () ->
                builder.build(new ExamPackageBuilder.BuildRequest(
                        List.of(invalid), SOURCE, LICENSE_BYTES, ExamPackageBuilder.QuizConfig.defaults(), null)));
        assertTrue(ex.getMessage().contains("Self-verification failed"));
    }

    @Test
    void builderAndCliSourcesContainOnlyAsciiCharacters() throws IOException {
        List<Path> dirs = List.of(
                Path.of("src/main/java/com/toeic/content/importing/builder"),
                Path.of("src/main/java/com/toeic/content/importing/cli"),
                Path.of("src/test/java/com/toeic/content/importing/builder"),
                Path.of("src/test/java/com/toeic/content/importing/cli")
        );
        for (Path dir : dirs) {
            if (!Files.exists(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    String content = Files.readString(file, StandardCharsets.UTF_8);
                    for (int i = 0; i < content.length(); i++) {
                        assertTrue(content.charAt(i) <= 0x7F,
                                "Non-ASCII character found in " + file + " at index " + i);
                    }
                }
            }
        }
    }

    private static A1ReadingConverter.Item item(String id, int part, String groupKey, String passage) {
        return new A1ReadingConverter.Item(
                id, part, groupKey, groupKey, "Question " + id + " _____?",
                List.of("opt1", "opt2", "opt3", "opt4"),
                0, "A", passage, null, List.of(), null, List.of(), List.of(0, 1, 2, 3));
    }
}
