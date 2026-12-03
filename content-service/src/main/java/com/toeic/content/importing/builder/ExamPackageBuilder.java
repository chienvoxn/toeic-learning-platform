package com.toeic.content.importing.builder;

import com.toeic.content.importing.converter.a1.A1ReadingConverter;
import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import com.toeic.content.importing.examschema.ExamValidationLimits;
import com.toeic.content.importing.examschema.ExamValidationReport;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pure offline, byte-deterministic builder for Exam Package v1 (Reading Part 5-7, no media).
 * No Spring, DB, network, or external process dependencies.
 */
public final class ExamPackageBuilder {
    private static final int SCHEMA_VERSION = 1;
    private static final String KIND_EXAM = "EXAM";
    private static final LocalDateTime FIXED_ZIP_TIME = LocalDateTime.of(1980, 1, 1, 0, 0, 0);
    private static final List<String> OPTION_KEYS = List.of("A", "B", "C", "D");

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    public record SourceInfo(String sourceId, String revision, String retrievedAt, String url) {
        public SourceInfo {
            if (isBlank(sourceId) || isBlank(revision)) {
                throw new IllegalArgumentException("sourceId and revision are required");
            }
        }
    }

    public record QuizConfig(String quizKeyPrefix, String titlePrefix, boolean premium, int maxQuestionsPerQuiz) {
        public QuizConfig {
            if (isBlank(quizKeyPrefix) || isBlank(titlePrefix)) {
                throw new IllegalArgumentException("quizKeyPrefix and titlePrefix are required");
            }
            if (maxQuestionsPerQuiz <= 0) {
                throw new IllegalArgumentException("maxQuestionsPerQuiz must be positive");
            }
        }

        public static QuizConfig defaults() {
            return new QuizConfig("toeic-reading", "TOEIC Reading", false,
                    ExamValidationLimits.defaults().maxQuestionsPerQuiz());
        }
    }

    public record BuildRequest(
            List<A1ReadingConverter.Item> items,
            SourceInfo source,
            byte[] licenseBytes,
            QuizConfig quizConfig,
            ExamValidationLimits limits
    ) {
        public BuildRequest {
            items = items == null ? List.of() : List.copyOf(items);
            Objects.requireNonNull(source, "source is required");
            licenseBytes = licenseBytes == null ? new byte[0] : licenseBytes.clone();
            quizConfig = quizConfig == null ? QuizConfig.defaults() : quizConfig;
            limits = limits == null ? ExamValidationLimits.defaults() : limits;
        }
    }

    public record BuildResult(
            byte[] zipBytes,
            String zipSha256,
            String packageId,
            ExamValidationReport validationReport,
            Map<String, byte[]> files
    ) {
        public BuildResult {
            zipBytes = zipBytes.clone();
            files = Map.copyOf(files);
        }

        @Override
        public byte[] zipBytes() {
            return zipBytes.clone();
        }
    }

    private record QuizBucket(String quizKey, int part, String title, boolean premium,
                              List<A1ReadingConverter.Item> items) {}

    public BuildResult build(BuildRequest request) {
        Objects.requireNonNull(request, "request is required");
        if (request.items().isEmpty()) {
            throw new ExamPackageBuildException("No accepted items to build exam package.");
        }
        if (request.licenseBytes().length == 0) {
            throw new ExamPackageBuildException("LICENSE.txt content is empty.");
        }

        int effectiveMaxPerQuiz = Math.min(request.quizConfig().maxQuestionsPerQuiz(),
                request.limits().maxQuestionsPerQuiz());

        List<QuizBucket> quizzes = partitionIntoQuizzes(request.items(), request.quizConfig(), effectiveMaxPerQuiz);

        Map<String, byte[]> passageFiles = new TreeMap<>();
        List<Map<String, Object>> questionNodes = new ArrayList<>();
        List<Map<String, Object>> answerKeyNodes = new ArrayList<>();

        for (QuizBucket quiz : quizzes) {
            int position = 1;
            for (A1ReadingConverter.Item item : quiz.items()) {
                String passageRef = null;
                if (item.passage() != null && !item.passage().isBlank()) {
                    byte[] passageBytes = item.passage().getBytes(StandardCharsets.UTF_8);
                    String passageSha = sha256Hex(passageBytes);
                    passageRef = "passages/" + passageSha.substring(0, 16) + ".txt";
                    passageFiles.putIfAbsent(passageRef, passageBytes);
                }

                questionNodes.add(buildQuestionNode(item, quiz.quizKey(), position, passageRef));
                answerKeyNodes.add(buildAnswerKeyNode(item));
                position++;
            }
        }

        byte[] questionsJson = writeCanonicalJson(questionNodes);
        byte[] answerKeyJson = writeCanonicalJson(answerKeyNodes);
        byte[] licenseBytes = request.licenseBytes();

        Map<String, byte[]> contentFiles = new TreeMap<>();
        contentFiles.put("answer-key.json", answerKeyJson);
        contentFiles.put("questions.json", questionsJson);
        contentFiles.put("LICENSE.txt", licenseBytes);
        contentFiles.putAll(passageFiles);

        String packageId = computePackageId(request.source(), contentFiles);
        byte[] manifestJson = writeCanonicalJson(buildManifestNode(packageId, request.source(), quizzes, contentFiles));

        Map<String, byte[]> orderedPackageFiles = new LinkedHashMap<>();
        orderedPackageFiles.put("manifest.json", manifestJson);
        orderedPackageFiles.put("questions.json", questionsJson);
        orderedPackageFiles.put("answer-key.json", answerKeyJson);
        for (Map.Entry<String, byte[]> entry : passageFiles.entrySet()) {
            orderedPackageFiles.put(entry.getKey(), entry.getValue());
        }
        orderedPackageFiles.put("LICENSE.txt", licenseBytes);

        byte[] zipBytes = createDeterministicZip(orderedPackageFiles);
        if (zipBytes.length > Sha256.DEFAULT_MAX_PACKAGE_BYTES) {
            throw new ExamPackageBuildException("Exam package exceeds maximum size of "
                    + Sha256.DEFAULT_MAX_PACKAGE_BYTES + " bytes (actual: " + zipBytes.length + ").");
        }

        ExamValidationReport report = selfVerify(zipBytes, request.limits());
        if (!report.valid()) {
            String firstError = report.issues().stream()
                    .filter(issue -> issue.severity() == com.toeic.content.importing.examschema.ExamValidationSeverity.ERROR)
                    .map(issue -> issue.code().name())
                    .findFirst()
                    .orElse("unknown");
            throw new ExamPackageBuildException("Self-verification failed: " + firstError
                    + " (errorCount=" + report.totalErrorCount() + ")");
        }

        return new BuildResult(zipBytes, sha256Hex(zipBytes), packageId, report, orderedPackageFiles);
    }

    private List<QuizBucket> partitionIntoQuizzes(List<A1ReadingConverter.Item> items,
                                                  QuizConfig config,
                                                  int maxPerQuiz) {
        Map<Integer, List<A1ReadingConverter.Item>> byPart = new TreeMap<>();
        for (A1ReadingConverter.Item item : items) {
            byPart.computeIfAbsent(item.part(), k -> new ArrayList<>()).add(item);
        }

        List<QuizBucket> result = new ArrayList<>();
        for (Map.Entry<Integer, List<A1ReadingConverter.Item>> entry : byPart.entrySet()) {
            int part = entry.getKey();
            List<List<A1ReadingConverter.Item>> groups = groupContiguous(entry.getValue());

            List<List<A1ReadingConverter.Item>> partQuizzes = new ArrayList<>();
            List<A1ReadingConverter.Item> current = new ArrayList<>();
            for (List<A1ReadingConverter.Item> group : groups) {
                if (group.size() > maxPerQuiz) {
                    throw new ExamPackageBuildException("Question group size (" + group.size()
                            + ") exceeds maxQuestionsPerQuiz (" + maxPerQuiz + ") in Part " + part + ".");
                }
                if (!current.isEmpty() && current.size() + group.size() > maxPerQuiz) {
                    partQuizzes.add(current);
                    current = new ArrayList<>();
                }
                current.addAll(group);
            }
            if (!current.isEmpty()) {
                partQuizzes.add(current);
            }

            int totalForPart = partQuizzes.size();
            for (int i = 0; i < totalForPart; i++) {
                String suffix = totalForPart == 1 ? "" : "-" + (i + 1);
                String quizKey = config.quizKeyPrefix() + "-part" + part + suffix;
                String title = config.titlePrefix() + " - Part " + part
                        + (totalForPart == 1 ? "" : " (" + (i + 1) + ")");
                result.add(new QuizBucket(quizKey, part, title, config.premium(), partQuizzes.get(i)));
            }
        }
        return result;
    }

    private List<List<A1ReadingConverter.Item>> groupContiguous(List<A1ReadingConverter.Item> items) {
        List<List<A1ReadingConverter.Item>> groups = new ArrayList<>();
        List<A1ReadingConverter.Item> currentGroup = new ArrayList<>();
        String currentKey = null;

        for (A1ReadingConverter.Item item : items) {
            String key = item.groupKey();
            if (key == null) {
                if (!currentGroup.isEmpty()) {
                    groups.add(currentGroup);
                    currentGroup = new ArrayList<>();
                    currentKey = null;
                }
                groups.add(List.of(item));
            } else if (key.equals(currentKey)) {
                currentGroup.add(item);
            } else {
                if (!currentGroup.isEmpty()) {
                    groups.add(currentGroup);
                }
                currentGroup = new ArrayList<>();
                currentGroup.add(item);
                currentKey = key;
            }
        }
        if (!currentGroup.isEmpty()) {
            groups.add(currentGroup);
        }
        return groups;
    }

    private Map<String, Object> buildQuestionNode(A1ReadingConverter.Item item,
                                                  String quizKey,
                                                  int position,
                                                  String passageRef) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("sourceItemId", item.sourceItemId());
        node.put("quizKey", quizKey);
        node.put("part", item.part());
        node.put("position", position);
        node.put("groupKey", item.groupKey());
        node.put("prompt", item.prompt());

        List<Map<String, Object>> options = new ArrayList<>();
        List<String> rawOptions = item.options();
        for (int i = 0; i < rawOptions.size(); i++) {
            String key = i < OPTION_KEYS.size() ? OPTION_KEYS.get(i) : String.valueOf((char) ('A' + i));
            Map<String, Object> opt = new LinkedHashMap<>();
            opt.put("key", key);
            opt.put("text", rawOptions.get(i));
            options.add(opt);
        }
        node.put("options", options);
        node.put("passageRef", passageRef);

        Map<String, Object> explanation = new LinkedHashMap<>();
        explanation.put("vi", null);
        explanation.put("en", null);
        node.put("explanation", explanation);

        if (item.tags() != null && !item.tags().isEmpty()) {
            node.put("tags", item.tags());
        }

        Map<String, Object> provenance = new LinkedHashMap<>();
        provenance.put("transform", item.transform());
        node.put("provenance", provenance);
        return node;
    }

    private Map<String, Object> buildAnswerKeyNode(A1ReadingConverter.Item item) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("sourceItemId", item.sourceItemId());
        node.put("correct", item.correct());
        return node;
    }

    private Map<String, Object> buildManifestNode(String packageId,
                                                  SourceInfo source,
                                                  List<QuizBucket> quizzes,
                                                  Map<String, byte[]> contentFiles) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schemaVersion", SCHEMA_VERSION);
        manifest.put("kind", KIND_EXAM);
        manifest.put("packageId", packageId);

        Map<String, Object> sourceNode = new LinkedHashMap<>();
        sourceNode.put("sourceId", source.sourceId());
        sourceNode.put("revision", source.revision());
        if (!isBlank(source.retrievedAt())) {
            sourceNode.put("retrievedAt", source.retrievedAt());
        }
        if (!isBlank(source.url())) {
            sourceNode.put("url", source.url());
        }
        manifest.put("source", sourceNode);

        List<Map<String, Object>> quizNodes = new ArrayList<>();
        for (QuizBucket q : quizzes) {
            Map<String, Object> qNode = new LinkedHashMap<>();
            qNode.put("quizKey", q.quizKey());
            qNode.put("part", q.part());
            qNode.put("title", q.title());
            qNode.put("premium", q.premium());
            qNode.put("questionCount", q.items().size());
            quizNodes.add(qNode);
        }
        manifest.put("quizzes", quizNodes);

        List<Map<String, Object>> fileNodes = new ArrayList<>();
        contentFiles.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .forEach(entry -> {
                    Map<String, Object> fNode = new LinkedHashMap<>();
                    fNode.put("path", entry.getKey());
                    fNode.put("sha256", sha256Hex(entry.getValue()));
                    fNode.put("bytes", entry.getValue().length);
                    fileNodes.add(fNode);
                });
        manifest.put("files", fileNodes);

        Map<String, Object> shuffleTransform = new LinkedHashMap<>();
        shuffleTransform.put("id", "shuffle");
        shuffleTransform.put("algorithm", "fy-sha256-v1");
        shuffleTransform.put("seedVersion", "v1");
        manifest.put("transforms", List.of(shuffleTransform));

        return manifest;
    }

    private String computePackageId(SourceInfo source, Map<String, byte[]> contentFiles) {
        Map<String, Object> seed = new LinkedHashMap<>();
        seed.put("sourceId", source.sourceId());
        seed.put("revision", source.revision());
        List<Map<String, Object>> hashes = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : contentFiles.entrySet()) {
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("path", entry.getKey());
            h.put("sha256", sha256Hex(entry.getValue()));
            hashes.add(h);
        }
        seed.put("files", hashes);
        return sha256Hex(writeCanonicalJson(seed));
    }

    private byte[] createDeterministicZip(Map<String, byte[]> orderedFiles) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.setLevel(Deflater.DEFAULT_COMPRESSION);
            for (Map.Entry<String, byte[]> entry : orderedFiles.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setMethod(ZipEntry.DEFLATED);
                zipEntry.setTimeLocal(FIXED_ZIP_TIME);
                zipEntry.setExtra(null);
                zos.putNextEntry(zipEntry);
                zos.write(entry.getValue());
                zos.closeEntry();
            }
        } catch (IOException e) {
            throw new ExamPackageBuildException("Failed to write deterministic ZIP", e);
        }
        return baos.toByteArray();
    }

    private ExamValidationReport selfVerify(byte[] zipBytes, ExamValidationLimits limits) {
        Path tempZip = null;
        try {
            tempZip = Files.createTempFile("exam-pkg-verify-", ".zip");
            Files.write(tempZip, zipBytes);

            SafeZipReader reader = new SafeZipReader(SafeZipReader.DEFAULT_LIMITS);
            Map<String, byte[]> extracted = new LinkedHashMap<>();
            reader.read(tempZip, (name, contents) -> extracted.put(name, contents.readAllBytes()));

            ExamPackageValidator validator = new ExamPackageValidator();
            return validator.validate(extracted, limits);
        } catch (IOException e) {
            throw new ExamPackageBuildException("Self-verification I/O failure", e);
        } finally {
            if (tempZip != null) {
                try {
                    Files.deleteIfExists(tempZip);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp verification file
                }
            }
        }
    }

    private static byte[] writeCanonicalJson(Object value) {
        return JSON.writeValueAsBytes(value);
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return Sha256.digest(new ByteArrayInputStream(bytes)).sha256();
        } catch (IOException e) {
            throw new IllegalStateException("In-memory SHA-256 failed", e);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
