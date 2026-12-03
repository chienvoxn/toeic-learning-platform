package com.toeic.content.importing.examschema;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.toeic.content.importing.core.Sha256;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Offline validator for Exam Package v1 (Reading Part 5-7, no media).
 * Pure Java, no Spring/DB/network/process dependencies.
 */
public final class ExamPackageValidator {
    private static final Pattern SOURCE_ITEM_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{1,120}$");
    private static final Pattern PASSAGE_PATH_PATTERN = Pattern.compile("^passages/[A-Za-z0-9._-]+\\.txt$");
    private static final Set<String> ALLOWED_ROOT_FILES = Set.of(
            "manifest.json", "questions.json", "answer-key.json", "LICENSE.txt"
    );
    private static final Set<String> VALID_OPTION_KEYS = Set.of("A", "B", "C", "D");

    private static final Set<String> MANIFEST_FIELDS = Set.of(
            "schemaVersion", "kind", "packageId", "source", "quizzes", "files", "transforms"
    );
    private static final Set<String> SOURCE_FIELDS = Set.of(
            "sourceId", "revision", "retrievedAt", "url"
    );
    private static final Set<String> QUIZ_FIELDS = Set.of(
            "quizKey", "part", "title", "premium", "questionCount"
    );
    private static final Set<String> FILE_ENTRY_FIELDS = Set.of(
            "path", "sha256", "bytes"
    );
    private static final Set<String> TRANSFORM_FIELDS = Set.of(
            "id", "algorithm", "seedVersion"
    );
    private static final Set<String> QUESTION_FIELDS = Set.of(
            "sourceItemId", "quizKey", "part", "position", "groupKey", "prompt",
            "options", "passageRef", "explanation", "tags", "difficulty", "provenance"
    );
    private static final Set<String> OPTION_FIELDS = Set.of("key", "text");
    private static final Set<String> EXPLANATION_FIELDS = Set.of("vi", "en");
    private static final Set<String> PROVENANCE_FIELDS = Set.of("transform");
    private static final Set<String> ANSWER_KEY_FIELDS = Set.of("sourceItemId", "correct");

    private static final int MAX_PROMPT_LENGTH = 2000;
    private static final int MAX_PASSAGE_LENGTH = 20000;
    private static final int MAX_OPTION_TEXT_LENGTH = 255;

    private final ObjectMapper objectMapper;

    public ExamPackageValidator() {
        this.objectMapper = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
    }

    public ExamValidationReport validate(Map<String, byte[]> files) {
        return validate(files, ExamValidationLimits.defaults());
    }

    public ExamValidationReport validate(Map<String, byte[]> rawFiles, ExamValidationLimits limits) {
        if (limits == null) {
            limits = ExamValidationLimits.defaults();
        }
        IssueCollector collector = new IssueCollector(limits);
        if (rawFiles == null || rawFiles.isEmpty()) {
            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "package",
                    "Package file map is empty.");
            return collector.buildReport(null, null, null, ExamValidationStats.empty());
        }

        TreeMap<String, byte[]> files = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : rawFiles.entrySet()) {
            String path = entry.getKey();
            byte[] content = entry.getValue();
            if (path == null || content == null) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "files",
                        "Null file path or content.");
                continue;
            }
            files.put(path, content);
        }

        // 1. Validate allowed file paths
        for (String path : files.keySet()) {
            if (!isAllowedPackagePath(path)) {
                collector.error(null, ExamValidationErrorCode.FIELD_UNSUPPORTED, path,
                        "Unsupported file or directory in Exam Package v1.");
            }
        }

        // 2. Check required files
        for (String required : List.of("manifest.json", "questions.json", "answer-key.json", "LICENSE.txt")) {
            if (!files.containsKey(required)) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, required,
                        "Required file is missing.");
            }
        }

        // 3. Parse manifest.json
        Integer schemaVersion = null;
        String packageId = null;
        ExamSourceDeclaration sourceDecl = null;
        Map<String, QuizSpec> quizzesByKey = new LinkedHashMap<>();
        List<FileManifestEntry> manifestFiles = new ArrayList<>();

        byte[] manifestBytes = files.get("manifest.json");
        if (manifestBytes != null) {
            JsonNode manifestNode = parseJsonStrict(manifestBytes, "manifest.json", limits, collector);
            if (manifestNode != null) {
                if (!manifestNode.isObject()) {
                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.json",
                            "manifest.json must be a JSON object.");
                } else {
                    checkUnknownFields(manifestNode, MANIFEST_FIELDS, "manifest", null, collector);

                    // schemaVersion
                    JsonNode svNode = manifestNode.get("schemaVersion");
                    if (svNode == null || svNode.isNull()) {
                        collector.error(null, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED, "schemaVersion",
                                "schemaVersion is required.");
                    } else if (!isExactInteger(svNode)) {
                        collector.error(null, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED, "schemaVersion",
                                "schemaVersion must be an integer.");
                    } else {
                        int sv = svNode.asInt();
                        schemaVersion = sv;
                        if (sv != 1) {
                            collector.error(null, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED, "schemaVersion",
                                    "Unsupported schemaVersion: " + sv);
                        }
                    }

                    // kind
                    String kind = readRequiredPlainString(manifestNode, "kind", "manifest.kind", null, collector);
                    if (kind != null && !"EXAM".equals(kind)) {
                        collector.error(null, ExamValidationErrorCode.IMPORT_SCHEMA_UNSUPPORTED, "kind",
                                "Unsupported package kind.");
                    }

                    // packageId
                    packageId = readRequiredPlainString(manifestNode, "packageId", "manifest.packageId", null, collector);

                    // source
                    JsonNode sourceNode = manifestNode.get("source");
                    if (sourceNode == null || !sourceNode.isObject()) {
                        collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.source",
                                "source object is required.");
                    } else {
                        checkUnknownFields(sourceNode, SOURCE_FIELDS, "manifest.source", null, collector);
                        String sourceId = readRequiredPlainString(sourceNode, "sourceId", "manifest.source.sourceId", null, collector);
                        String revision = readRequiredPlainString(sourceNode, "revision", "manifest.source.revision", null, collector);
                        String retrievedAt = readOptionalPlainString(sourceNode, "retrievedAt", "manifest.source.retrievedAt", null, collector);
                        String url = readOptionalPlainString(sourceNode, "url", "manifest.source.url", null, collector);
                        sourceDecl = new ExamSourceDeclaration(sourceId, revision, retrievedAt, url);
                    }

                    // quizzes
                    JsonNode quizzesNode = manifestNode.get("quizzes");
                    if (quizzesNode == null || !quizzesNode.isArray() || quizzesNode.isEmpty()) {
                        collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.quizzes",
                                "quizzes array must be non-empty.");
                    } else {
                        for (int i = 0; i < quizzesNode.size(); i++) {
                            JsonNode qn = quizzesNode.get(i);
                            String fieldPrefix = "manifest.quizzes[" + i + "]";
                            if (!qn.isObject()) {
                                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fieldPrefix,
                                        "Quiz entry must be an object.");
                                continue;
                            }
                            checkUnknownFields(qn, QUIZ_FIELDS, fieldPrefix, null, collector);
                            String quizKey = readRequiredPlainString(qn, "quizKey", fieldPrefix + ".quizKey", null, collector);
                            Integer part = readRequiredIntInRange(qn, "part", 5, 7, fieldPrefix + ".part", null, collector);
                            readRequiredPlainString(qn, "title", fieldPrefix + ".title", null, collector);
                            readRequiredBoolean(qn, "premium", fieldPrefix + ".premium", null, collector);
                            Integer qCount = readRequiredIntInRange(qn, "questionCount", 1, limits.maxQuestionsPerQuiz(),
                                    fieldPrefix + ".questionCount", null, collector);
                            if (quizKey != null) {
                                if (quizzesByKey.containsKey(quizKey)) {
                                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR,
                                            fieldPrefix + ".quizKey", "Duplicate quizKey.");
                                } else if (part != null && qCount != null) {
                                    quizzesByKey.put(quizKey, new QuizSpec(quizKey, part, qCount));
                                }
                            }
                        }
                    }

                    // files
                    JsonNode filesNode = manifestNode.get("files");
                    if (filesNode == null || !filesNode.isArray()) {
                        collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                                "files array is required.");
                    } else {
                        for (int i = 0; i < filesNode.size(); i++) {
                            JsonNode fn = filesNode.get(i);
                            String fieldPrefix = "manifest.files[" + i + "]";
                            if (!fn.isObject()) {
                                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fieldPrefix,
                                        "File entry must be an object.");
                                continue;
                            }
                            checkUnknownFields(fn, FILE_ENTRY_FIELDS, fieldPrefix, null, collector);
                            String path = readRequiredPlainString(fn, "path", fieldPrefix + ".path", null, collector);
                            String sha256 = readRequiredPlainString(fn, "sha256", fieldPrefix + ".sha256", null, collector);
                            Long bytes = readRequiredNonNegativeLong(fn, "bytes", fieldPrefix + ".bytes", null, collector);
                            if (path != null) {
                                if (!isSafeRelativePath(path)) {
                                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR,
                                            fieldPrefix + ".path", "Unsafe or non-relative file path.");
                                } else {
                                    manifestFiles.add(new FileManifestEntry(path, sha256, bytes));
                                }
                            }
                        }
                    }

                    // transforms (optional or required array)
                    JsonNode transformsNode = manifestNode.get("transforms");
                    if (transformsNode != null && !transformsNode.isNull()) {
                        if (!transformsNode.isArray()) {
                            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.transforms",
                                    "transforms must be an array.");
                        } else {
                            for (int i = 0; i < transformsNode.size(); i++) {
                                JsonNode tn = transformsNode.get(i);
                                String fieldPrefix = "manifest.transforms[" + i + "]";
                                if (!tn.isObject()) {
                                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fieldPrefix,
                                            "Transform entry must be an object.");
                                    continue;
                                }
                                checkUnknownFields(tn, TRANSFORM_FIELDS, fieldPrefix, null, collector);
                                readRequiredPlainString(tn, "id", fieldPrefix + ".id", null, collector);
                                readRequiredPlainString(tn, "algorithm", fieldPrefix + ".algorithm", null, collector);
                                readRequiredPlainString(tn, "seedVersion", fieldPrefix + ".seedVersion", null, collector);
                            }
                        }
                    }
                }
            }
        }

        // 4. Verify manifest.files[] against actual package files (excluding manifest.json)
        Map<String, String> actualSha256ByPath = new HashMap<>();
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if ("manifest.json".equals(path)) {
                continue;
            }
            Sha256.Result digest = computeSha256(entry.getValue());
            actualSha256ByPath.put(path, digest.sha256());
        }

        Set<String> seenManifestPaths = new HashSet<>();
        for (FileManifestEntry entry : manifestFiles) {
            if ("manifest.json".equals(entry.path())) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "manifest.json must not be listed in manifest.files.");
                continue;
            }
            if (!seenManifestPaths.add(entry.path())) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "Duplicate path in manifest.files: " + entry.path());
                continue;
            }
            byte[] actualBytes = files.get(entry.path());
            if (actualBytes == null) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "File listed in manifest.files is missing: " + entry.path());
                continue;
            }
            if (entry.bytes() != null && entry.bytes() != actualBytes.length) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "Byte size mismatch for file: " + entry.path());
            }
            String actualHash = actualSha256ByPath.get(entry.path());
            if (entry.sha256() == null || !entry.sha256().equalsIgnoreCase(actualHash)) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "SHA-256 mismatch for file: " + entry.path());
            }
        }
        for (String actualPath : files.keySet()) {
            if (!"manifest.json".equals(actualPath) && !seenManifestPaths.contains(actualPath)) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.files",
                        "Package file is not listed in manifest.files: " + actualPath);
            }
        }

        // 5. Validate passages (UTF-8 & length)
        Map<String, String> validPassages = new HashMap<>();
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if (PASSAGE_PATH_PATTERN.matcher(path).matches()) {
                String text = decodeUtf8Strict(entry.getValue(), path, collector);
                if (text != null) {
                    if (containsDisallowedControlChars(text, true)) {
                        collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, path,
                                "Passage contains disallowed control characters.");
                    } else if (text.length() > MAX_PASSAGE_LENGTH) {
                        collector.error(null, ExamValidationErrorCode.ITEM_PASSAGE_MISSING, path,
                                "Passage exceeds maximum length of " + MAX_PASSAGE_LENGTH + " characters.");
                    } else {
                        validPassages.put(path, text);
                    }
                }
            }
        }

        // 6. Parse and validate questions.json
        Map<String, Set<String>> optionKeysByItemId = new LinkedHashMap<>();
        Map<String, Integer> actualCountByQuiz = new HashMap<>();
        Map<String, List<Integer>> positionsByQuiz = new HashMap<>();
        Map<Integer, Integer> questionsByPart = new LinkedHashMap<>();
        questionsByPart.put(5, 0);
        questionsByPart.put(6, 0);
        questionsByPart.put(7, 0);

        int totalQuestions = 0;
        int part6Groups = 0;
        int part7Groups = 0;
        int missingExplanation = 0;
        int missingVi = 0;
        int missingEn = 0;

        // Track group contiguity & passageRef consistency
        Set<String> closedGroups = new HashSet<>();
        String currentGroupKey = null;
        String currentGroupPassageRef = null;
        String currentGroupQuizKey = null;

        byte[] questionsBytes = files.get("questions.json");
        if (questionsBytes != null) {
            JsonNode questionsNode = parseJsonStrict(questionsBytes, "questions.json", limits, collector);
            if (questionsNode != null) {
                if (!questionsNode.isArray()) {
                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "questions.json",
                            "questions.json must be a JSON array.");
                } else {
                    totalQuestions = questionsNode.size();
                    if (totalQuestions > limits.maxQuestionsPerPackage()) {
                        collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "questions.json",
                                "Total questions exceed package limit of " + limits.maxQuestionsPerPackage());
                    } else {
                        for (int i = 0; i < questionsNode.size(); i++) {
                        JsonNode qNode = questionsNode.get(i);
                        if (!qNode.isObject()) {
                            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR,
                                    "questions[" + i + "]", "Question entry must be an object.");
                            continue;
                        }

                        // Check sourceItemId first for reporting context
                        String itemId = readRequiredPlainString(qNode, "sourceItemId",
                                "questions[" + i + "].sourceItemId", null, collector);
                        if (itemId != null) {
                            if (!SOURCE_ITEM_ID_PATTERN.matcher(itemId).matches()) {
                                collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR,
                                        "sourceItemId", "Invalid sourceItemId format or length.");
                            }
                            if (optionKeysByItemId.containsKey(itemId)) {
                                collector.error(itemId, ExamValidationErrorCode.ITEM_DUPLICATE_ID,
                                        "sourceItemId", "Duplicate sourceItemId.");
                            }
                        }

                        checkUnknownFields(qNode, QUESTION_FIELDS, "question", itemId, collector);

                        String quizKey = readRequiredPlainString(qNode, "quizKey", "quizKey", itemId, collector);
                        Integer part = readRequiredIntInRange(qNode, "part", 5, 7, "part", itemId, collector);
                        Integer position = readRequiredIntInRange(qNode, "position", 1, limits.maxQuestionsPerPackage(),
                                "position", itemId, collector);
                        String groupKey = readOptionalPlainString(qNode, "groupKey", "groupKey", itemId, collector);
                        String prompt = readRequiredPlainString(qNode, "prompt", "prompt", itemId, collector);
                        if (prompt != null && prompt.length() > MAX_PROMPT_LENGTH) {
                            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "prompt",
                                    "Prompt exceeds maximum length of " + MAX_PROMPT_LENGTH);
                        }

                        if (part != null) {
                            questionsByPart.merge(part, 1, Integer::sum);
                        }

                        if (quizKey != null) {
                            QuizSpec quizSpec = quizzesByKey.get(quizKey);
                            if (quizSpec == null) {
                                collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "quizKey",
                                        "quizKey not found in manifest.");
                            } else {
                                if (part != null && !part.equals(quizSpec.part())) {
                                    collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "part",
                                            "Question part does not match quiz part.");
                                }
                                actualCountByQuiz.merge(quizKey, 1, Integer::sum);
                                if (position != null) {
                                    positionsByQuiz.computeIfAbsent(quizKey, k -> new ArrayList<>()).add(position);
                                }
                            }
                        }

                        // Options
                        Set<String> optionKeys = validateOptions(qNode.get("options"), itemId, collector);
                        if (itemId != null && !optionKeysByItemId.containsKey(itemId)) {
                            optionKeysByItemId.put(itemId, optionKeys);
                        }

                        // passageRef & groupKey rules
                        String passageRef = readOptionalPlainString(qNode, "passageRef", "passageRef", itemId, collector);
                        if (passageRef != null) {
                            if (!isSafeRelativePath(passageRef) || !PASSAGE_PATH_PATTERN.matcher(passageRef).matches()) {
                                collector.error(itemId, ExamValidationErrorCode.ITEM_PASSAGE_MISSING, "passageRef",
                                        "Invalid passageRef path.");
                            } else if (!files.containsKey(passageRef) || !validPassages.containsKey(passageRef)) {
                                collector.error(itemId, ExamValidationErrorCode.ITEM_PASSAGE_MISSING, "passageRef",
                                        "Referenced passage is missing or invalid.");
                            }
                        }

                        if (part != null) {
                            if (part == 5) {
                                if (passageRef != null) {
                                    collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "passageRef",
                                            "Part 5 questions must not have passageRef.");
                                }
                                if (groupKey != null) {
                                    collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "groupKey",
                                            "Part 5 questions must not have groupKey.");
                                }
                                if (currentGroupKey != null) {
                                    closedGroups.add(currentGroupKey);
                                    currentGroupKey = null;
                                    currentGroupPassageRef = null;
                                    currentGroupQuizKey = null;
                                }
                            } else {
                                // Part 6 or 7
                                if (passageRef == null || passageRef.isBlank()) {
                                    collector.error(itemId, ExamValidationErrorCode.ITEM_PASSAGE_MISSING, "passageRef",
                                            "Part 6/7 questions must have a passageRef.");
                                }
                                if (groupKey == null) {
                                    collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "groupKey",
                                            "Part 6/7 questions must have a groupKey.");
                                } else {
                                    if (!groupKey.equals(currentGroupKey)) {
                                        if (currentGroupKey != null) {
                                            closedGroups.add(currentGroupKey);
                                        }
                                        if (closedGroups.contains(groupKey)) {
                                            collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "groupKey",
                                                    "Questions with the same groupKey must be contiguous.");
                                        } else {
                                            if (part == 6) {
                                                part6Groups++;
                                            } else {
                                                part7Groups++;
                                            }
                                        }
                                        currentGroupKey = groupKey;
                                        currentGroupPassageRef = passageRef;
                                        currentGroupQuizKey = quizKey;
                                    } else {
                                        if (currentGroupPassageRef == null ? passageRef != null : !currentGroupPassageRef.equals(passageRef)) {
                                            collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "passageRef",
                                                    "Questions in the same group must share the same passageRef.");
                                        }
                                        if (currentGroupQuizKey == null ? quizKey != null : !currentGroupQuizKey.equals(quizKey)) {
                                            collector.error(itemId, ExamValidationErrorCode.ITEM_GROUP_INCONSISTENT, "quizKey",
                                                    "Questions in the same group must belong to the same quizKey.");
                                        }
                                    }
                                }
                            }
                        }

                        // Explanation
                        JsonNode expNode = qNode.get("explanation");
                        if (expNode == null || !expNode.isObject()) {
                            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "explanation",
                                    "explanation object is required.");
                        } else {
                            checkUnknownFields(expNode, EXPLANATION_FIELDS, "explanation", itemId, collector);
                            String vi = readOptionalPlainString(expNode, "vi", "explanation.vi", itemId, collector);
                            String en = readOptionalPlainString(expNode, "en", "explanation.en", itemId, collector);
                            boolean viBlank = vi == null || vi.isBlank();
                            boolean enBlank = en == null || en.isBlank();
                            if (viBlank) {
                                missingVi++;
                            }
                            if (enBlank) {
                                missingEn++;
                            }
                            if (viBlank && enBlank) {
                                missingExplanation++;
                                collector.warn(itemId, ExamValidationErrorCode.ITEM_EXPLANATION_MISSING, "explanation",
                                        "Both vi and en explanations are missing.");
                            }
                        }

                        // Provenance
                        JsonNode provNode = qNode.get("provenance");
                        if (provNode == null || !provNode.isObject()) {
                            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "provenance",
                                    "provenance object is required.");
                        } else {
                            checkUnknownFields(provNode, PROVENANCE_FIELDS, "provenance", itemId, collector);
                            JsonNode transformNode = provNode.get("transform");
                            if (transformNode == null || !transformNode.isArray()) {
                                collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "provenance.transform",
                                        "provenance.transform must be an array.");
                            } else {
                                for (int t = 0; t < transformNode.size(); t++) {
                                    JsonNode tn = transformNode.get(t);
                                    if (!tn.isTextual() || containsDisallowedControlChars(tn.asText(), false)) {
                                        collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR,
                                                "provenance.transform[" + t + "]", "Transform entry must be a plain string.");
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        // Verify quiz questionCount & contiguous positions from 1
        for (QuizSpec quiz : quizzesByKey.values()) {
            int actual = actualCountByQuiz.getOrDefault(quiz.quizKey(), 0);
            if (actual != quiz.questionCount()) {
                collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "manifest.quizzes",
                        "Question count mismatch for quiz " + quiz.quizKey());
            }
            List<Integer> positions = positionsByQuiz.getOrDefault(quiz.quizKey(), List.of());
            for (int idx = 0; idx < positions.size(); idx++) {
                if (positions.get(idx) != idx + 1) {
                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "position",
                            "Positions in quiz " + quiz.quizKey() + " must be contiguous starting from 1.");
                    break;
                }
            }
        }

        // 7. Parse and validate answer-key.json
        byte[] answerKeyBytes = files.get("answer-key.json");
        if (answerKeyBytes != null) {
            JsonNode akNode = parseJsonStrict(answerKeyBytes, "answer-key.json", limits, collector);
            if (akNode != null) {
                if (!akNode.isArray()) {
                    collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, "answer-key.json",
                            "answer-key.json must be a JSON array.");
                } else {
                    Set<String> seenAnswerIds = new HashSet<>();
                    for (int i = 0; i < akNode.size(); i++) {
                        JsonNode entry = akNode.get(i);
                        if (!entry.isObject()) {
                            collector.error(null, ExamValidationErrorCode.ITEM_ANSWER_INVALID,
                                    "answer-key[" + i + "]", "Answer key entry must be an object.");
                            continue;
                        }
                        String itemId = readRequiredPlainString(entry, "sourceItemId",
                                "answer-key[" + i + "].sourceItemId", null, collector);
                        checkUnknownFields(entry, ANSWER_KEY_FIELDS, "answer-key", itemId, collector);
                        String correct = readRequiredPlainString(entry, "correct",
                                "answer-key[" + i + "].correct", itemId, collector);

                        if (itemId != null) {
                            if (!seenAnswerIds.add(itemId)) {
                                collector.error(itemId, ExamValidationErrorCode.ITEM_ANSWER_INVALID,
                                        "sourceItemId", "Duplicate sourceItemId in answer-key.");
                                continue;
                            }
                            Set<String> validKeys = optionKeysByItemId.get(itemId);
                            if (validKeys == null) {
                                collector.error(itemId, ExamValidationErrorCode.ITEM_ANSWER_INVALID,
                                        "sourceItemId", "Answer key references unknown sourceItemId.");
                            } else if (correct == null || !validKeys.contains(correct)) {
                                // Do NOT include the 'correct' value in the error message
                                collector.error(itemId, ExamValidationErrorCode.ITEM_ANSWER_INVALID,
                                        "correct", "Answer key correct value is not among valid option keys.");
                            }
                        }
                    }
                    for (String expectedId : optionKeysByItemId.keySet()) {
                        if (!seenAnswerIds.contains(expectedId)) {
                            collector.error(expectedId, ExamValidationErrorCode.ITEM_ANSWER_INVALID,
                                    "answer-key", "Missing answer-key entry for question.");
                        }
                    }
                }
            }
        }

        ExamValidationStats stats = new ExamValidationStats(
                quizzesByKey.size(),
                totalQuestions,
                questionsByPart,
                part6Groups,
                part7Groups,
                missingExplanation,
                missingVi,
                missingEn
        );
        return collector.buildReport(schemaVersion, packageId, sourceDecl, stats);
    }

    private Set<String> validateOptions(JsonNode optionsNode, String itemId, IssueCollector collector) {
        Set<String> keys = new HashSet<>();
        if (optionsNode == null || !optionsNode.isArray() || optionsNode.size() != 4) {
            collector.error(itemId, ExamValidationErrorCode.ITEM_OPTIONS_INVALID, "options",
                    "Question must have exactly 4 options (A-D).");
            return keys;
        }
        for (int i = 0; i < optionsNode.size(); i++) {
            JsonNode opt = optionsNode.get(i);
            String field = "options[" + i + "]";
            if (!opt.isObject()) {
                collector.error(itemId, ExamValidationErrorCode.ITEM_OPTIONS_INVALID, field,
                        "Option must be an object.");
                continue;
            }
            checkUnknownFields(opt, OPTION_FIELDS, field, itemId, collector);
            String key = readRequiredPlainString(opt, "key", field + ".key", itemId, collector);
            String text = readRequiredPlainString(opt, "text", field + ".text", itemId, collector);
            if (key != null) {
                if (!VALID_OPTION_KEYS.contains(key)) {
                    collector.error(itemId, ExamValidationErrorCode.ITEM_OPTIONS_INVALID, field + ".key",
                            "Option key must be one of A, B, C, D.");
                } else if (!keys.add(key)) {
                    collector.error(itemId, ExamValidationErrorCode.ITEM_OPTIONS_INVALID, field + ".key",
                            "Duplicate option key.");
                }
            }
            if (text != null && text.length() > MAX_OPTION_TEXT_LENGTH) {
                collector.error(itemId, ExamValidationErrorCode.ITEM_OPTIONS_INVALID, field + ".text",
                        "Option text exceeds maximum length of " + MAX_OPTION_TEXT_LENGTH);
            }
        }
        return keys;
    }

    private JsonNode parseJsonStrict(byte[] bytes, String fileName, ExamValidationLimits limits, IssueCollector collector) {
        if (bytes.length > limits.maxJsonFileBytes()) {
            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fileName,
                    "JSON file exceeds size limit of " + limits.maxJsonFileBytes() + " bytes.");
            return null;
        }
        String text = decodeUtf8Strict(bytes, fileName, collector);
        if (text == null) {
            return null;
        }
        if (text.isBlank()) {
            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fileName,
                    "JSON file is empty.");
            return null;
        }
        try {
            return objectMapper.readTree(text);
        } catch (JacksonException ex) {
            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, fileName,
                    "Malformed JSON or duplicate key.");
            return null;
        }
    }

    private String decodeUtf8Strict(byte[] bytes, String field, IssueCollector collector) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            collector.error(null, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, field,
                    "Invalid UTF-8 encoding.");
            return null;
        }
    }

    private void checkUnknownFields(JsonNode obj, Set<String> allowed, String prefix, String itemId, IssueCollector collector) {
        Iterator<String> names = obj.propertyNames().iterator();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                collector.error(itemId, ExamValidationErrorCode.FIELD_UNSUPPORTED, prefix + "." + name,
                        "Unsupported field: " + name);
            }
        }
    }

    private String readRequiredPlainString(JsonNode obj, String field, String reportField, String itemId, IssueCollector collector) {
        JsonNode node = obj.get(field);
        if (node == null || node.isNull()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Required field is missing.");
            return null;
        }
        if (!node.isTextual()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must be a string.");
            return null;
        }
        String val = node.asText();
        if (val.isBlank()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must not be blank.");
            return null;
        }
        if (containsDisallowedControlChars(val, false)) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field contains disallowed control characters.");
            return null;
        }
        return val;
    }

    private String readOptionalPlainString(JsonNode obj, String field, String reportField, String itemId, IssueCollector collector) {
        JsonNode node = obj.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must be a string or null.");
            return null;
        }
        String val = node.asText();
        if (containsDisallowedControlChars(val, false)) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field contains disallowed control characters.");
            return null;
        }
        return val;
    }

    private Integer readRequiredIntInRange(JsonNode obj, String field, int min, int max, String reportField,
                                           String itemId, IssueCollector collector) {
        JsonNode node = obj.get(field);
        if (node == null || node.isNull()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Required integer field is missing.");
            return null;
        }
        if (!isExactInteger(node)) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must be an exact integer.");
            return null;
        }
        BigInteger big = node.bigIntegerValue();
        if (big.compareTo(BigInteger.valueOf(min)) < 0 || big.compareTo(BigInteger.valueOf(max)) > 0) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Integer out of allowed range [" + min + ", " + max + "].");
            return null;
        }
        return big.intValue();
    }

    private Long readRequiredNonNegativeLong(JsonNode obj, String field, String reportField,
                                             String itemId, IssueCollector collector) {
        JsonNode node = obj.get(field);
        if (node == null || node.isNull()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Required integer field is missing.");
            return null;
        }
        if (!isExactInteger(node)) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must be an exact integer.");
            return null;
        }
        BigInteger big = node.bigIntegerValue();
        if (big.signum() < 0 || big.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Integer out of allowed range.");
            return null;
        }
        return big.longValue();
    }

    private void readRequiredBoolean(JsonNode obj, String field, String reportField, String itemId, IssueCollector collector) {
        JsonNode node = obj.get(field);
        if (node == null || node.isNull() || !node.isBoolean()) {
            collector.error(itemId, ExamValidationErrorCode.SCHEMA_VALIDATION_ERROR, reportField,
                    "Field must be a boolean.");
        }
    }

    private static boolean isExactInteger(JsonNode node) {
        if (node.isIntegralNumber()) {
            return true;
        }
        if (node.isBigDecimal()) {
            return false;
        }
        return false;
    }

    private static boolean containsDisallowedControlChars(String text, boolean allowNewlinesAndTabs) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0x7F || c < 0x20) {
                if (allowNewlinesAndTabs && (c == '\n' || c == '\r' || c == '\t')) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedPackagePath(String path) {
        return ALLOWED_ROOT_FILES.contains(path) || PASSAGE_PATH_PATTERN.matcher(path).matches();
    }

    private static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        if (path.startsWith("/") || path.startsWith("\\") || path.contains("://") || path.contains("..")) {
            return false;
        }
        return !path.contains("\\");
    }

    private static Sha256.Result computeSha256(byte[] content) {
        try {
            return Sha256.digest(new ByteArrayInputStream(content));
        } catch (IOException e) {
            throw new IllegalStateException("Unexpected IOException on byte array", e);
        }
    }

    private record QuizSpec(String quizKey, int part, int questionCount) {
    }

    private record FileManifestEntry(String path, String sha256, Long bytes) {
    }

    private static final class IssueCollector {
        private final ExamValidationLimits limits;
        private final List<ExamValidationIssue> issues = new ArrayList<>();
        private int errorCount = 0;
        private int warningCount = 0;
        private boolean truncated = false;

        private IssueCollector(ExamValidationLimits limits) {
            this.limits = limits;
        }

        void error(String sourceItemId, ExamValidationErrorCode code, String field, String message) {
            errorCount++;
            if (issues.size() < limits.maxErrorsInReport()) {
                issues.add(new ExamValidationIssue(
                        sourceItemId,
                        ExamValidationSeverity.ERROR,
                        code,
                        field,
                        truncateMessage(message)
                ));
            } else {
                truncated = true;
            }
        }

        void warn(String sourceItemId, ExamValidationErrorCode code, String field, String message) {
            warningCount++;
            if (issues.size() < limits.maxErrorsInReport()) {
                issues.add(new ExamValidationIssue(
                        sourceItemId,
                        ExamValidationSeverity.WARN,
                        code,
                        field,
                        truncateMessage(message)
                ));
            } else {
                truncated = true;
            }
        }

        private String truncateMessage(String message) {
            if (message == null) {
                return "";
            }
            int max = limits.maxMessageLength();
            if (message.length() <= max) {
                return message;
            }
            return message.substring(0, Math.max(0, max - 3)) + "...";
        }

        ExamValidationReport buildReport(Integer schemaVersion, String packageId,
                                         ExamSourceDeclaration source, ExamValidationStats stats) {
            return new ExamValidationReport(
                    errorCount == 0,
                    schemaVersion,
                    packageId,
                    source,
                    stats,
                    issues,
                    truncated,
                    errorCount,
                    warningCount
            );
        }
    }
}
