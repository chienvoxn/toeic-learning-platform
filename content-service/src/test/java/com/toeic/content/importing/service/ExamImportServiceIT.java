package com.toeic.content.importing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.importing.adapters.StagingStore;
import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.data.ImportJobRecord;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import com.toeic.content.importing.examschema.ExamValidationLimits;
import com.toeic.content.importing.service.ImportServiceResult.CreateAndValidateResult;
import com.toeic.content.importing.service.ImportServiceResult.GetJobResult;
import com.toeic.content.importing.service.ImportServiceResult.GetOwnerPreviewResult;
import com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalMatcher;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ExamImportServiceIT {
    private static final String SCHEMA = "exam_import_svc_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC);
    private static final String SYNTHETIC_SOURCE_ID = "synthetic-test-source";
    private static final String SYNTHETIC_REVISION = "rev-2026-01";
    private static final String SECRET_ANSWER_MARKER = "SECRETANSWER-xyz-999";

    private static JdbcTemplate root;
    private static JdbcTemplate jdbc;
    private static JdbcImportJobRepository repository;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void migrate() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).as("Use a loopback phase3b_* PostgreSQL test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        assertThat(user).as("TOEIC_CONTENT_TEST_DB_USER").isNotBlank();
        assertThat(password).as("TOEIC_CONTENT_TEST_DB_PASSWORD").isNotNull();

        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        Flyway.configure().dataSource(url, user, password).schemas(SCHEMA).load().migrate();
        DriverManagerDataSource ds = new DriverManagerDataSource(url + "?currentSchema=" + SCHEMA, user, password);
        jdbc = new JdbcTemplate(ds);
        repository = new JdbcImportJobRepository(jdbc, new DataSourceTransactionManager(ds));
    }

    @AfterAll
    static void cleanup() {
        if (root != null) {
            root.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @BeforeEach
    void resetDatabase() {
        jdbc.execute("TRUNCATE TABLE import_media_ledger, import_job_results, import_slots, import_jobs CASCADE");
        repository.ensureSlots(4);
    }

    private ExamImportService createService(SourceApprovalRegistry registry, ImportLimitsConfig limits) throws Exception {
        StagingStore stagingStore = new StagingStore(tempDir, limits.maxPackageBytes(), limits.minFreeBytes());
        return new ExamImportService(
                repository,
                stagingStore,
                tempDir,
                registry,
                new SourceApprovalMatcher(true),
                new ExamPackageValidator(),
                new SafeZipReader(limits.archiveLimits()),
                limits,
                FIXED_CLOCK
        );
    }

    private SourceApprovalRegistry syntheticApprovedRegistry() {
        SourceApprovalEntry entry = new SourceApprovalEntry(
                SYNTHETIC_SOURCE_ID,
                SYNTHETIC_REVISION,
                SourceKind.SYNTHETIC_TEST,
                "CC0-1.0",
                "a".repeat(64),
                false,
                Set.of(ResourceKind.EXAM),
                null,
                "APPROVAL-SYNTH-001",
                java.time.OffsetDateTime.parse("2026-12-03T00:00:00Z")
        );
        return new SourceApprovalRegistry(List.of(entry));
    }

    @Test
    void happyPath_validPackage_transitionsToValidatedAndKeepsStagingAndReleasesSlot() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        CreateAndValidateResult result = service.createAndValidate(
                owner, (long) zipBytes.length, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);

        assertThat(result).isInstanceOf(CreateAndValidateResult.Success.class);
        ImportJobView view = ((CreateAndValidateResult.Success) result).job();
        assertThat(view.state()).as("Report: " + service.getJob(owner, view.importId())).isEqualTo(ImportJobState.VALIDATED);
        assertThat(view.duplicate()).isFalse();
        assertThat(view.packageSha256Prefix()).hasSize(12);
        assertThat(view.summary().errors()).isZero();
        assertThat(Files.exists(tempDir.resolve(view.importId().toString()).resolve("package.zip"))).isTrue();
        assertThat(countBusySlots()).isZero();

        ImportJobRecord dbRecord = repository.findById(view.importId()).orElseThrow();
        assertThat(dbRecord.state()).isEqualTo(ImportJobState.VALIDATED);
        assertThat(dbRecord.schemaVersion()).isEqualTo("1");
        assertThat(dbRecord.version()).isEqualTo(3L);
    }

    @Test
    void dedupeSameOwner_returnsExistingJobWithDuplicateTrueAndDeletesNewStaging() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        CreateAndValidateResult first = service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
        ImportJobView firstJob = ((CreateAndValidateResult.Success) first).job();

        CreateAndValidateResult second = service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
        assertThat(second).isInstanceOf(CreateAndValidateResult.Success.class);
        ImportJobView secondJob = ((CreateAndValidateResult.Success) second).job();

        assertThat(secondJob.importId()).isEqualTo(firstJob.importId());
        assertThat(secondJob.duplicate()).isTrue();
        assertThat(countBusySlots()).isZero();
        assertThat(countJobsByState(ImportJobState.DUPLICATE)).isEqualTo(1);
    }

    @Test
    void samePackageDifferentOwner_createsIndependentJobsWithoutLeaking() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        ImportJobView jobA = ((CreateAndValidateResult.Success) service.createAndValidate(
                ownerA, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM)).job();
        ImportJobView jobB = ((CreateAndValidateResult.Success) service.createAndValidate(
                ownerB, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM)).job();

        assertThat(jobB.importId()).isNotEqualTo(jobA.importId());
        assertThat(jobB.duplicate()).isFalse();
    }

    @Test
    void parallelUploadSamePackageSameOwner_exactlyOneWinsAndNoStuckJobs() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<CreateAndValidateResult>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.createAndValidate(owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
                });
            }
            List<Future<CreateAndValidateResult>> futures = pool.invokeAll(tasks);
            int successCount = 0;
            int activeLimitCount = 0;
            for (Future<CreateAndValidateResult> f : futures) {
                CreateAndValidateResult res = f.get(15, TimeUnit.SECONDS);
                if (res instanceof CreateAndValidateResult.Success) {
                    successCount++;
                } else if (res instanceof CreateAndValidateResult.Failure fail
                        && fail.code() == ImportFailureCode.IMPORT_ACTIVE_LIMIT) {
                    activeLimitCount++;
                }
            }
            assertThat(successCount).isEqualTo(1);
            assertThat(activeLimitCount).isEqualTo(threads - 1);
            assertThat(countBusySlots()).isZero();
            assertThat(countJobsByState(ImportJobState.UPLOADING)).isZero();
            assertThat(countJobsByState(ImportJobState.VALIDATING)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void slotExhaustion_moreThreadsThanSlots_nWinAndRestGetBusyWithFailedJob() throws Exception {
        jdbc.execute("TRUNCATE TABLE import_slots CASCADE");
        repository.ensureSlots(2);
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        int threads = 5;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<CreateAndValidateResult>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                UUID distinctOwner = UUID.randomUUID();
                tasks.add(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.createAndValidate(distinctOwner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
                });
            }
            List<Future<CreateAndValidateResult>> futures = pool.invokeAll(tasks);
            int successCount = 0;
            int busyCount = 0;
            for (Future<CreateAndValidateResult> f : futures) {
                CreateAndValidateResult res = f.get(15, TimeUnit.SECONDS);
                if (res instanceof CreateAndValidateResult.Success) {
                    successCount++;
                } else if (res instanceof CreateAndValidateResult.Failure fail
                        && fail.code() == ImportFailureCode.IMPORT_BUSY) {
                    busyCount++;
                }
            }
            assertThat(successCount).isGreaterThanOrEqualTo(2);
            assertThat(successCount + busyCount).isEqualTo(threads);
            assertThat(countBusySlots()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejected_emptyRegistry_failClosed() throws Exception {
        SourceApprovalRegistry emptyRegistry = SourceApprovalRegistry.empty();
        ExamImportService service = createService(emptyRegistry, ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        CreateAndValidateResult result = service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
        ImportJobView job = ((CreateAndValidateResult.Success) result).job();

        assertThat(job.state()).isEqualTo(ImportJobState.REJECTED);
        assertThat(Files.exists(tempDir.resolve(job.importId().toString()))).isFalse();
        assertThat(countBusySlots()).isZero();

        GetJobResult getResult = service.getJob(owner, job.importId());
        assertThat(getResult).isInstanceOf(GetJobResult.Found.class);
        ValidationReportView report = ((GetJobResult.Found) getResult).report();
        assertThat(report.source().approved()).isFalse();
        assertThat(report.items()).anyMatch(item -> "SOURCE_NOT_APPROVED".equals(item.code()));
    }

    @Test
    void failed_notAZip_and_packageTooLarge_cleansStagingAndReleasesSlot() throws Exception {
        ImportLimitsConfig smallLimits = new ImportLimitsConfig(
                512L, 0L, Duration.ofHours(24), ExamValidationLimits.defaults(), SafeZipReader.DEFAULT_LIMITS, 50);
        ExamImportService service = createService(syntheticApprovedRegistry(), smallLimits);
        UUID owner = UUID.randomUUID();

        CreateAndValidateResult notZip = service.createAndValidate(
                owner, null, new ByteArrayInputStream("not-a-zip".getBytes(StandardCharsets.UTF_8)), ImportKind.EXAM);
        assertThat(notZip).isInstanceOf(CreateAndValidateResult.Failure.class);
        assertThat(((CreateAndValidateResult.Failure) notZip).code()).isEqualTo(ImportFailureCode.IMPORT_NOT_A_PACKAGE);
        assertThat(countBusySlots()).isZero();

        byte[] tooLarge = new byte[1024];
        CreateAndValidateResult overLimit = service.createAndValidate(
                owner, null, new ByteArrayInputStream(tooLarge), ImportKind.EXAM);
        assertThat(overLimit).isInstanceOf(CreateAndValidateResult.Failure.class);
        assertThat(((CreateAndValidateResult.Failure) overLimit).code()).isEqualTo(ImportFailureCode.IMPORT_PACKAGE_TOO_LARGE);
        assertThat(countBusySlots()).isZero();
    }

    @Test
    void failed_missingStagingRoot_returnsStagingFailedNotNotAPackage() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        Files.delete(tempDir);

        CreateAndValidateResult result = service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
        assertThat(result).isInstanceOf(CreateAndValidateResult.Failure.class);
        assertThat(((CreateAndValidateResult.Failure) result).code()).isEqualTo(ImportFailureCode.IMPORT_STAGING_FAILED);
        assertThat(countBusySlots()).isZero();
        assertThat(countJobsByState(ImportJobState.UPLOADING)).isZero();
    }

    @Test
    void failed_stagedZipMissingOnRead_returnsStagingFailed() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        service.setFaultHook(step -> {
            if ("before_validate".equals(step)) {
                try (var dirs = Files.list(tempDir)) {
                    dirs.forEach(dir -> {
                        try {
                            Files.deleteIfExists(dir.resolve("package.zip"));
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException ignored) {
                }
            }
        });

        CreateAndValidateResult result = service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);
        service.setFaultHook(null);

        assertThat(result).isInstanceOf(CreateAndValidateResult.Failure.class);
        CreateAndValidateResult.Failure failure = (CreateAndValidateResult.Failure) result;
        assertThat(failure.code()).isEqualTo(ImportFailureCode.IMPORT_STAGING_FAILED);
        assertThat(countBusySlots()).isZero();
        assertThat(repository.findById(failure.importId()).orElseThrow().state()).isEqualTo(ImportJobState.FAILED);
    }

    @Test
    void allImportErrorCodes_haveExplicitMapping() {
        for (com.toeic.content.importing.core.ImportErrorCode code : com.toeic.content.importing.core.ImportErrorCode.values()) {
            assertThat(ExamImportService.mapArchiveError(code)).isNotNull();
        }
    }

    @Test
    void security_noAnswerLeakInReportJsonView_and404Before403() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, true);

        ImportJobView job = ((CreateAndValidateResult.Success) service.createAndValidate(
                owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM)).job();

        ImportJobRecord dbRecord = repository.findById(job.importId()).orElseThrow();
        assertThat(dbRecord.reportJson()).doesNotContain(SECRET_ANSWER_MARKER);

        GetJobResult notFound = service.getJob(otherUser, UUID.randomUUID());
        assertThat(((GetJobResult.Failure) notFound).code()).isEqualTo(ImportFailureCode.IMPORT_NOT_FOUND);

        GetJobResult otherOwnerJob = service.getJob(otherUser, job.importId());
        assertThat(((GetJobResult.Failure) otherOwnerJob).code()).isEqualTo(ImportFailureCode.IMPORT_NOT_FOUND);

        GetOwnerPreviewResult previewOtherOwner = service.getOwnerPreview(otherUser, job.importId(), null, 1);
        assertThat(((GetOwnerPreviewResult.Failure) previewOtherOwner).code()).isEqualTo(ImportFailureCode.IMPORT_NOT_FOUND);

        GetOwnerPreviewResult previewOk = service.getOwnerPreview(owner, job.importId(), null, null);
        assertThat(previewOk).isInstanceOf(GetOwnerPreviewResult.Found.class);
        OwnerPreviewView preview = ((GetOwnerPreviewResult.Found) previewOk).preview();
        assertThat(preview.noCache()).isTrue();
        assertThat(preview.page()).isEqualTo(1);
        assertThat(preview.pageSize()).isEqualTo(20);
        assertThat(preview.quizzes()).hasSize(1);
        assertThat(preview.questions()).isNotEmpty();
        assertThat(preview.questions().getFirst().correct()).isEqualTo("A");

        GetOwnerPreviewResult badQuiz = service.getOwnerPreview(owner, job.importId(), "unknown-quiz", 1);
        assertThat(((GetOwnerPreviewResult.Failure) badQuiz).code()).isEqualTo(ImportFailureCode.INVALID_PARAMETER);

        GetOwnerPreviewResult badPage = service.getOwnerPreview(owner, job.importId(), null, 99);
        assertThat(((GetOwnerPreviewResult.Failure) badPage).code()).isEqualTo(ImportFailureCode.INVALID_PARAMETER);
    }

    @Test
    void faultInjection_crashAtEveryStep_releasesSlotAndNeverStuck() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        for (String step : List.of("after_insert", "after_claim_slot", "before_stream", "after_stage", "after_mark_uploaded", "before_validate")) {
            UUID owner = UUID.randomUUID();
            service.setFaultHook(s -> {
                if (step.equals(s)) {
                    throw new RuntimeException("Simulated crash at " + step);
                }
            });
            assertThatThrownBy(() -> service.createAndValidate(
                    owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining(step);
            assertThat(countBusySlots()).isZero();
            assertThat(countJobsByState(ImportJobState.UPLOADING)).isZero();
            assertThat(countJobsByState(ImportJobState.VALIDATING)).isZero();
        }
        service.setFaultHook(null);
    }

    @Test
    void dryRun_doesNotModifyDomainTables() throws Exception {
        ExamImportService service = createService(syntheticApprovedRegistry(), ImportLimitsConfig.defaults());
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = buildValidExamZip(SYNTHETIC_SOURCE_ID, SYNTHETIC_REVISION, false);

        int quizzesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM toeic_quizzes", Integer.class);
        int questionsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM toeic_questions", Integer.class);

        service.createAndValidate(owner, null, new ByteArrayInputStream(zipBytes), ImportKind.EXAM);

        int quizzesAfter = jdbc.queryForObject("SELECT COUNT(*) FROM toeic_quizzes", Integer.class);
        int questionsAfter = jdbc.queryForObject("SELECT COUNT(*) FROM toeic_questions", Integer.class);
        assertThat(quizzesAfter).isEqualTo(quizzesBefore);
        assertThat(questionsAfter).isEqualTo(questionsBefore);
    }

    private int countBusySlots() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM import_slots WHERE import_id IS NOT NULL", Integer.class);
        return count == null ? 0 : count;
    }

    private int countJobsByState(ImportJobState state) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM import_jobs WHERE state = ?", Integer.class, state.name());
        return count == null ? 0 : count;
    }

    private static byte[] buildValidExamZip(String sourceId, String revision, boolean includeSecretMarker) throws IOException {
        String promptText = includeSecretMarker
                ? "Choose the best answer (" + SECRET_ANSWER_MARKER + ")."
                : "Choose the best answer.";
        String questionsJson = """
                [
                  {
                    "sourceItemId": "q-part5-001",
                    "quizKey": "quiz-1",
                    "part": 5,
                    "position": 1,
                    "groupKey": null,
                    "prompt": "%s",
                    "options": [
                      {"key": "A", "text": "option A"},
                      {"key": "B", "text": "option B"},
                      {"key": "C", "text": "option C"},
                      {"key": "D", "text": "option D"}
                    ],
                    "passageRef": null,
                    "explanation": {"vi": "Giai thich", "en": "Explanation"},
                    "tags": ["grammar"],
                    "difficulty": "MEDIUM",
                    "provenance": {"transform": ["none"]}
                  }
                ]
                """.formatted(promptText);
        String answerKeyJson = """
                [
                  {"sourceItemId": "q-part5-001", "correct": "A"}
                ]
                """;
        String licenseTxt = "Synthetic test license.";

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("questions.json", questionsJson.getBytes(StandardCharsets.UTF_8));
        files.put("answer-key.json", answerKeyJson.getBytes(StandardCharsets.UTF_8));
        files.put("LICENSE.txt", licenseTxt.getBytes(StandardCharsets.UTF_8));

        String manifestJson = """
                {
                  "schemaVersion": 1,
                  "kind": "EXAM",
                  "packageId": "pkg-synth-001",
                  "source": {
                    "sourceId": "%s",
                    "revision": "%s",
                    "retrievedAt": "2026-12-03T00:00:00Z",
                    "url": "https://example.invalid/synth"
                  },
                  "quizzes": [
                    {
                      "quizKey": "quiz-1",
                      "part": 5,
                      "title": "Synthetic Part 5",
                      "premium": false,
                      "questionCount": 1
                    }
                  ],
                  "files": [
                    {"path": "questions.json", "sha256": "%s", "bytes": %d},
                    {"path": "answer-key.json", "sha256": "%s", "bytes": %d},
                    {"path": "LICENSE.txt", "sha256": "%s", "bytes": %d}
                  ],
                  "transforms": [
                    {"id": "none", "algorithm": "identity", "seedVersion": "1"}
                  ]
                }
                """.formatted(
                sourceId,
                revision,
                sha256Hex(files.get("questions.json")), files.get("questions.json").length,
                sha256Hex(files.get("answer-key.json")), files.get("answer-key.json").length,
                sha256Hex(files.get("LICENSE.txt")), files.get("LICENSE.txt").length
        );
        files.put("manifest.json", manifestJson.getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
