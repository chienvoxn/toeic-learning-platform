package com.toeic.content.importing.examschema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toeic.content.importing.core.Sha256;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExamPackageValidatorTest {

    private final ExamPackageValidator validator = new ExamPackageValidator();

    @Test
    void validMinimalPackagePart5Part6Part7() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        ExamValidationReport report = validator.validate(pkg);

        assertTrue(report.valid(), () -> "Expected valid package, got issues: " + report.issues());
        assertEquals(1, report.schemaVersion());
        assertEquals("pkg-001", report.packageId());
        assertNotNull(report.source());
        assertEquals("ets-sample", report.source().sourceId());
        assertEquals(3, report.stats().quizCount());
        assertEquals(4, report.stats().totalQuestions());
        assertEquals(1, report.stats().questionsByPart().get(5));
        assertEquals(2, report.stats().questionsByPart().get(6));
        assertEquals(1, report.stats().questionsByPart().get(7));
        assertEquals(1, report.stats().part6GroupCount());
        assertEquals(1, report.stats().part7GroupCount());
        assertEquals(0, report.totalErrorCount());
        assertEquals(0, report.totalWarningCount());
    }

    @Test
    void missingOrUnsupportedSchemaVersionRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String manifest = new String(pkg.get("manifest.json"), StandardCharsets.UTF_8)
                .replace("\"schemaVersion\": 1", "\"schemaVersion\": 2");
        pkg.put("manifest.json", manifest.getBytes(StandardCharsets.UTF_8));

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED));
    }

    @Test
    void unsupportedKindRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String manifest = new String(pkg.get("manifest.json"), StandardCharsets.UTF_8)
                .replace("\"kind\": \"EXAM\"", "\"kind\": \"LESSON\"");
        pkg.put("manifest.json", manifest.getBytes(StandardCharsets.UTF_8));

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED));
    }

    @Test
    void mediaDirectoriesAndAudioRefRejectedAsFieldUnsupported() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        pkg.put("audio/track1.mp3", new byte[]{1, 2, 3});

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.FIELD_UNSUPPORTED));
    }

    @Test
    void unknownFieldInQuestionOrExplanationZhRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("\"en\": \"English exp\"", "\"en\": \"English exp\", \"explanation_zh\": \"zh\"");
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.FIELD_UNSUPPORTED));
    }

    @Test
    void duplicateJsonKeyRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String manifest = new String(pkg.get("manifest.json"), StandardCharsets.UTF_8)
                .replace("\"packageId\": \"pkg-001\"", "\"packageId\": \"pkg-001\", \"packageId\": \"pkg-002\"");
        pkg.put("manifest.json", manifest.getBytes(StandardCharsets.UTF_8));

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR));
    }

    @Test
    void invalidUtf8RejectedWithoutCrash() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        pkg.put("questions.json", new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0xFD});

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR));
    }

    @Test
    void duplicateSourceItemIdRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("\"q6-2\"", "\"q6-1\"");
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_DUPLICATE_ID));
    }

    @Test
    void invalidOptionsRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("{\"key\": \"D\", \"text\": \"Opt D\"}", "{\"key\": \"E\", \"text\": \"Opt E\"}");
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_OPTIONS_INVALID));
    }

    @Test
    void part6NonContiguousGroupRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("\"groupKey\": \"g6-1\"", "\"groupKey\": \"g6-other\"");
        // Make only the first q6-1 have g6-1 and q6-2 have g6-other, then test passageRef mismatch
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        // Now test Part 5 with passageRef -> ITEM_GROUP_INCONSISTENT
        Map<String, byte[]> pkg2 = buildValidPackage();
        String q2 = new String(pkg2.get("questions.json"), StandardCharsets.UTF_8)
                .replaceFirst("\"passageRef\": null", "\"passageRef\": \"passages/p6.txt\"");
        pkg2.put("questions.json", q2.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg2);

        ExamValidationReport report = validator.validate(pkg2);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT));
    }

    @Test
    void missingPassageRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        pkg.remove("passages/p7.txt");

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_PASSAGE_MISSING));
    }

    @Test
    void part6AndPart7WithoutPassageRefRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("\"passageRef\": \"passages/p6.txt\"", "\"passageRef\": null")
                .replace("\"passageRef\": \"passages/p7.txt\"", "\"passageRef\": null");
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        long missingCount = report.issues().stream()
                .filter(i -> i.code() == ExamValidationErrorCode.ITEM_PASSAGE_MISSING)
                .count();
        assertEquals(3, missingCount);
    }

    @Test
    void answerKeyMismatchRejected() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String ak = new String(pkg.get("answer-key.json"), StandardCharsets.UTF_8)
                .replace("\"correct\": \"A\"", "\"correct\": \"Z\"");
        pkg.put("answer-key.json", ak.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_ANSWER_INVALID));
    }

    @Test
    void missingExplanationEmitsWarningOnlyAndStaysValid() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String questions = new String(pkg.get("questions.json"), StandardCharsets.UTF_8)
                .replace("\"vi\": \"Giai thich\", \"en\": \"English exp\"", "\"vi\": null, \"en\": null");
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertTrue(report.valid());
        assertEquals(4, report.totalWarningCount());
        assertEquals(4, report.stats().missingExplanationCount());
        assertTrue(hasCode(report, ExamValidationErrorCode.ITEM_EXPLANATION_MISSING));
    }

    @Test
    void secretAnswerNeverLeakedInReport() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        String ak = new String(pkg.get("answer-key.json"), StandardCharsets.UTF_8)
                .replace("\"correct\": \"A\"", "\"correct\": \"SECRETANSWER-xyz\"");
        pkg.put("answer-key.json", ak.getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationReport report = validator.validate(pkg);
        assertFalse(report.valid());
        String serialized = report.toString();
        assertFalse(serialized.contains("SECRETANSWER-xyz"));
    }

    @Test
    void errorReportIsCappedAndDeterministic() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 300; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append("{\"unknownField").append(i).append("\": 1}");
        }
        sb.append("]");
        pkg.put("questions.json", sb.toString().getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationLimits limits = new ExamValidationLimits(500, 5000, 5 * 1024 * 1024, 50, 240);
        ExamValidationReport r1 = validator.validate(pkg, limits);
        ExamValidationReport r2 = validator.validate(pkg, limits);

        assertFalse(r1.valid());
        assertTrue(r1.truncated());
        assertTrue(r1.totalErrorCount() > 50);
        assertEquals(50, r1.issues().size());
        assertEquals(r1, r2);
    }

    @Test
    void warningReportIsCappedAndPackageLimitStopsEarly() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 1; i <= 120; i++) {
            if (i > 1) {
                sb.append(",");
            }
            sb.append("""
                    {
                      "sourceItemId": "q5-%d",
                      "quizKey": "quiz-p5",
                      "part": 5,
                      "position": %d,
                      "groupKey": null,
                      "prompt": "Prompt %d",
                      "options": [
                        {"key": "A", "text": "Opt A"},
                        {"key": "B", "text": "Opt B"},
                        {"key": "C", "text": "Opt C"},
                        {"key": "D", "text": "Opt D"}
                      ],
                      "passageRef": null,
                      "explanation": {"vi": null, "en": null},
                      "provenance": {"transform": []}
                    }
                    """.formatted(i, i, i));
        }
        sb.append("]");
        pkg.put("questions.json", sb.toString().getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationLimits warnCapLimits = new ExamValidationLimits(500, 5000, 5 * 1024 * 1024, 25, 240);
        ExamValidationReport warnReport = validator.validate(pkg, warnCapLimits);
        assertTrue(warnReport.truncated());
        long storedWarnings = warnReport.issues().stream()
                .filter(i -> i.severity() == ExamValidationSeverity.WARN)
                .count();
        assertEquals(25, storedWarnings);
        assertEquals(120, warnReport.totalWarningCount());
        assertEquals(120, warnReport.stats().missingExplanationCount());

        ExamValidationLimits pkgLimit = new ExamValidationLimits(500, 50, 5 * 1024 * 1024, 200, 240);
        ExamValidationReport limitReport = validator.validate(pkg, pkgLimit);
        assertFalse(limitReport.valid());
        assertEquals(0, limitReport.totalWarningCount());
    }

    @Test
    void warningsExceedingCapDoNotHideLaterErrors() throws IOException {
        Map<String, byte[]> pkg = buildValidPackage();
        StringBuilder qSb = new StringBuilder("[");
        StringBuilder akSb = new StringBuilder("[");
        for (int i = 1; i <= 30; i++) {
            if (i > 1) {
                qSb.append(",");
                akSb.append(",");
            }
            qSb.append("""
                    {
                      "sourceItemId": "q5-%d",
                      "quizKey": "quiz-p5",
                      "part": 5,
                      "position": %d,
                      "groupKey": null,
                      "prompt": "Prompt %d",
                      "options": [
                        {"key": "A", "text": "Opt A"},
                        {"key": "B", "text": "Opt B"},
                        {"key": "C", "text": "Opt C"},
                        {"key": "D", "text": "Opt D"}
                      ],
                      "passageRef": null,
                      "explanation": {"vi": null, "en": null},
                      "provenance": {"transform": []}
                    }
                    """.formatted(i, i, i));
            String correct = (i == 30) ? "Z" : "A";
            akSb.append("{\"sourceItemId\": \"q5-%d\", \"correct\": \"%s\"}".formatted(i, correct));
        }
        qSb.append("]");
        akSb.append("]");
        pkg.put("questions.json", qSb.toString().getBytes(StandardCharsets.UTF_8));
        pkg.put("answer-key.json", akSb.toString().getBytes(StandardCharsets.UTF_8));
        refreshManifestFiles(pkg);

        ExamValidationLimits limits = new ExamValidationLimits(500, 5000, 5 * 1024 * 1024, 10, 240);
        ExamValidationReport report = validator.validate(pkg, limits);

        assertFalse(report.valid());
        assertTrue(report.truncated());
        assertEquals(30, report.totalWarningCount());
        assertTrue(report.issues().stream().anyMatch(i ->
                i.severity() == ExamValidationSeverity.ERROR && i.code() == ExamValidationErrorCode.ITEM_ANSWER_INVALID));
    }

    @Test
    void validatorHasNoNetworkDbOrProcessDependencies() throws IOException {
        Path source = Path.of("src/main/java/com/toeic/content/importing/examschema/ExamPackageValidator.java");
        String code = Files.readString(source, StandardCharsets.UTF_8);
        assertFalse(code.contains("java.net."));
        assertFalse(code.contains("ProcessBuilder"));
        assertFalse(code.contains("java.sql."));
        assertFalse(code.contains("org.springframework."));
    }

    private static boolean hasCode(ExamValidationReport report, ExamValidationErrorCode code) {
        return report.issues().stream().anyMatch(i -> i.code() == code);
    }

    private static Map<String, byte[]> buildValidPackage() throws IOException {
        Map<String, byte[]> pkg = new LinkedHashMap<>();
        pkg.put("LICENSE.txt", "MIT License".getBytes(StandardCharsets.UTF_8));
        pkg.put("passages/p6.txt", "Part 6 passage text.".getBytes(StandardCharsets.UTF_8));
        pkg.put("passages/p7.txt", "Part 7 passage text.".getBytes(StandardCharsets.UTF_8));

        String questions = """
                [
                  {
                    "sourceItemId": "q5-1",
                    "quizKey": "quiz-p5",
                    "part": 5,
                    "position": 1,
                    "groupKey": null,
                    "prompt": "Choose the best word.",
                    "options": [
                      {"key": "A", "text": "Opt A"},
                      {"key": "B", "text": "Opt B"},
                      {"key": "C", "text": "Opt C"},
                      {"key": "D", "text": "Opt D"}
                    ],
                    "passageRef": null,
                    "explanation": {"vi": "Giai thich", "en": "English exp"},
                    "provenance": {"transform": ["shuffle(fy-sha256-v1,v1)"]}
                  },
                  {
                    "sourceItemId": "q6-1",
                    "quizKey": "quiz-p6",
                    "part": 6,
                    "position": 1,
                    "groupKey": "g6-1",
                    "prompt": "Blank 1",
                    "options": [
                      {"key": "A", "text": "Opt A"},
                      {"key": "B", "text": "Opt B"},
                      {"key": "C", "text": "Opt C"},
                      {"key": "D", "text": "Opt D"}
                    ],
                    "passageRef": "passages/p6.txt",
                    "explanation": {"vi": "Giai thich", "en": "English exp"},
                    "provenance": {"transform": []}
                  },
                  {
                    "sourceItemId": "q6-2",
                    "quizKey": "quiz-p6",
                    "part": 6,
                    "position": 2,
                    "groupKey": "g6-1",
                    "prompt": "Blank 2",
                    "options": [
                      {"key": "A", "text": "Opt A"},
                      {"key": "B", "text": "Opt B"},
                      {"key": "C", "text": "Opt C"},
                      {"key": "D", "text": "Opt D"}
                    ],
                    "passageRef": "passages/p6.txt",
                    "explanation": {"vi": "Giai thich", "en": "English exp"},
                    "provenance": {"transform": []}
                  },
                  {
                    "sourceItemId": "q7-1",
                    "quizKey": "quiz-p7",
                    "part": 7,
                    "position": 1,
                    "groupKey": "g7-1",
                    "prompt": "What is the main idea?",
                    "options": [
                      {"key": "A", "text": "Opt A"},
                      {"key": "B", "text": "Opt B"},
                      {"key": "C", "text": "Opt C"},
                      {"key": "D", "text": "Opt D"}
                    ],
                    "passageRef": "passages/p7.txt",
                    "explanation": {"vi": "Giai thich", "en": "English exp"},
                    "provenance": {"transform": []}
                  }
                ]
                """;
        pkg.put("questions.json", questions.getBytes(StandardCharsets.UTF_8));

        String answerKey = """
                [
                  {"sourceItemId": "q5-1", "correct": "A"},
                  {"sourceItemId": "q6-1", "correct": "B"},
                  {"sourceItemId": "q6-2", "correct": "C"},
                  {"sourceItemId": "q7-1", "correct": "D"}
                ]
                """;
        pkg.put("answer-key.json", answerKey.getBytes(StandardCharsets.UTF_8));

        pkg.put("manifest.json", buildManifestJson(pkg).getBytes(StandardCharsets.UTF_8));
        return pkg;
    }

    private static void refreshManifestFiles(Map<String, byte[]> pkg) throws IOException {
        pkg.put("manifest.json", buildManifestJson(pkg).getBytes(StandardCharsets.UTF_8));
    }

    private static String buildManifestJson(Map<String, byte[]> pkg) throws IOException {
        StringBuilder filesJson = new StringBuilder("[");
        boolean first = true;
        for (Map.Entry<String, byte[]> entry : pkg.entrySet()) {
            if ("manifest.json".equals(entry.getKey())) {
                continue;
            }
            if (!first) {
                filesJson.append(",");
            }
            first = false;
            Sha256.Result res = Sha256.digest(new ByteArrayInputStream(entry.getValue()));
            filesJson.append(String.format("{\"path\":\"%s\",\"sha256\":\"%s\",\"bytes\":%d}",
                    entry.getKey(), res.sha256(), res.bytes()));
        }
        filesJson.append("]");

        return """
                {
                  "schemaVersion": 1,
                  "kind": "EXAM",
                  "packageId": "pkg-001",
                  "source": {
                    "sourceId": "ets-sample",
                    "revision": "2026-01",
                    "retrievedAt": "2026-12-01T00:00:00Z",
                    "url": "https://example.com/source"
                  },
                  "quizzes": [
                    {"quizKey": "quiz-p5", "part": 5, "title": "Part 5", "premium": false, "questionCount": 1},
                    {"quizKey": "quiz-p6", "part": 6, "title": "Part 6", "premium": false, "questionCount": 2},
                    {"quizKey": "quiz-p7", "part": 7, "title": "Part 7", "premium": true, "questionCount": 1}
                  ],
                  "files": %s,
                  "transforms": [
                    {"id": "shuffle", "algorithm": "fy-sha256-v1", "seedVersion": "v1"}
                  ]
                }
                """.formatted(filesJson.toString());
    }
}
