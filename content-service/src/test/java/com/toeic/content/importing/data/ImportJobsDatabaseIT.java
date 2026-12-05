package com.toeic.content.importing.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.core.ImportMediaState;
import com.toeic.content.importing.core.ImportResultKind;
import com.toeic.content.importing.core.ImportResultState;
import com.toeic.content.importing.data.JdbcImportJobRepository.AcquireCommitResult;
import com.toeic.content.importing.data.JdbcImportJobRepository.CreateJobResult;
import com.toeic.content.importing.data.JdbcImportJobRepository.MarkUploadedResult;
import com.toeic.content.importing.data.JdbcImportJobRepository.TransitionResult;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class ImportJobsDatabaseIT {
    private static final String SCHEMA = "import_jobs_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String SHA_A = "a".repeat(64);
    private static final String SHA_B = "b".repeat(64);

    private static JdbcTemplate root;
    private static JdbcTemplate jdbc;
    private static JdbcImportJobRepository repo;

    private static OffsetDateTime futureExpiry() {
        return OffsetDateTime.now(ZoneOffset.UTC).plusDays(30);
    }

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
        repo = new JdbcImportJobRepository(jdbc, new DataSourceTransactionManager(ds));
    }

    @AfterAll
    static void cleanup() {
        if (root != null) {
            root.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void schemaV10CreatesExpectedTablesAndPartialUniqueIndexes() {
        List<String> tables = jdbc.queryForList("""
                SELECT tablename
                FROM pg_tables
                WHERE schemaname = ?
                  AND tablename IN ('import_jobs', 'import_job_results', 'import_media_ledger', 'import_slots')
                ORDER BY tablename
                """, String.class, SCHEMA);
        assertThat(tables).containsExactly(
                "import_job_results", "import_jobs", "import_media_ledger", "import_slots");

        String activeOwnerDef = jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = ? AND indexname = 'import_jobs_active_owner_uidx'
                """, String.class, SCHEMA);
        assertThat(activeOwnerDef)
                .contains("CREATE UNIQUE INDEX")
                .contains("(owner_user_id)")
                .contains("UPLOADING")
                .contains("UPLOADED")
                .contains("VALIDATING")
                .contains("COMMITTING")
                .doesNotContain("VALIDATED")
                .doesNotContain("FAILED_COMMIT");

        String dedupeDef = jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = ? AND indexname = 'import_jobs_dedupe_uidx'
                """, String.class, SCHEMA);
        assertThat(dedupeDef)
                .contains("CREATE UNIQUE INDEX")
                .contains("(owner_user_id, kind, package_sha256)")
                .contains("package_sha256 IS NOT NULL")
                .contains("UPLOADED")
                .contains("COMMITTED")
                .contains("FAILED_COMMIT");

        String slotDef = jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = ? AND indexname = 'import_slots_import_uidx'
                """, String.class, SCHEMA);
        assertThat(slotDef).contains("CREATE UNIQUE INDEX", "(import_id)", "import_id IS NOT NULL");

        Integer ledgerUniqueCount = jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint c
                JOIN pg_namespace n ON n.oid = c.connamespace
                WHERE n.nspname = ? AND c.conname = 'import_media_ledger_import_ref_key' AND c.contype = 'u'
                """, Integer.class, SCHEMA);
        assertThat(ledgerUniqueCount).isEqualTo(1);
    }

    @Test
    void concurrentCreateUploadingJobAllowsOnlyOneActivePerOwner() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        int threads = 6;
        List<CreateJobResult> results = runConcurrently(threads, i ->
                repo.createUploadingJob(UUID.randomUUID(), owner, ImportKind.EXAM, futureExpiry()));

        long createdCount = results.stream().filter(r -> r instanceof CreateJobResult.Created).count();
        long limitCount = results.stream().filter(r -> r instanceof CreateJobResult.ActiveLimit).count();
        assertThat(createdCount).isEqualTo(1);
        assertThat(limitCount).isEqualTo(threads - 1);

        // Other owner is unaffected
        assertThat(repo.createUploadingJob(UUID.randomUUID(), otherOwner, ImportKind.EXAM, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);
    }

    @Test
    void validatedAndFailedCommitDoNotBlockNewUploadingJobForSameOwner() {
        UUID owner = UUID.randomUUID();
        UUID job1 = UUID.randomUUID();
        assertThat(repo.createUploadingJob(job1, owner, ImportKind.EXAM, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);
        repo.markUploaded(job1, owner, ImportKind.EXAM, SHA_A, 100L);
        repo.transition(job1, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(job1, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        // VALIDATED does not block a new UPLOADING job for the same owner
        UUID job2 = UUID.randomUUID();
        assertThat(repo.createUploadingJob(job2, owner, ImportKind.LESSON, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);

        // Move job2 to FAILED first, then move job1 to FAILED_COMMIT; still does not block job3
        repo.transition(job2, ImportJobState.UPLOADING, ImportJobState.FAILED, 0L);
        AcquireCommitResult acq = repo.acquireCommit(job1, 3L, 30);
        assertThat(acq).isInstanceOf(AcquireCommitResult.Acquired.class);
        assertThat(repo.failCommit(job1, ((AcquireCommitResult.Acquired) acq).fenceToken())).isTrue();

        UUID job3 = UUID.randomUUID();
        assertThat(repo.createUploadingJob(job3, owner, ImportKind.EXAM, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);
    }

    @Test
    void concurrentClaimSlotEnforcesGlobalLimitAndReleaseAllowsReclaim() throws Exception {
        repo.ensureSlots(3);
        repo.ensureSlots(3); // idempotent

        UUID owner = UUID.randomUUID();
        int contenders = 6;
        List<UUID> jobIds = new ArrayList<>();
        for (int i = 0; i < contenders; i++) {
            UUID jobId = UUID.randomUUID();
            // Create jobs in VALIDATED-like non-active state? No, create for distinct owners to avoid active limit
            repo.createUploadingJob(jobId, UUID.randomUUID(), ImportKind.EXAM, futureExpiry());
            jobIds.add(jobId);
        }

        List<Boolean> claimed = runConcurrently(contenders, i -> repo.claimSlot(jobIds.get(i)));
        long winners = claimed.stream().filter(Boolean::booleanValue).count();
        assertThat(winners).isEqualTo(3);

        List<UUID> assignedJobs = jdbc.queryForList(
                "SELECT import_id FROM import_slots WHERE import_id IS NOT NULL", UUID.class);
        assertThat(assignedJobs).hasSize(3);
        assertThat(Set.copyOf(assignedJobs)).hasSize(3);

        // Shrinking ensureSlots(1) does not delete held slots
        repo.ensureSlots(1);
        Integer slotCount = jdbc.queryForObject("SELECT count(*) FROM import_slots", Integer.class);
        assertThat(slotCount).isEqualTo(3);

        // Release one slot and reclaim
        UUID releasedJob = assignedJobs.get(0);
        repo.releaseSlot(releasedJob);
        repo.releaseSlot(releasedJob); // idempotent

        UUID newJob = UUID.randomUUID();
        repo.createUploadingJob(newJob, owner, ImportKind.EXAM, futureExpiry());
        assertThat(repo.claimSlot(newJob)).isTrue();

        // Clean up slots for other tests
        for (UUID id : jobIds) {
            repo.releaseSlot(id);
        }
        repo.releaseSlot(newJob);
    }

    @Test
    void concurrentMarkUploadedDeduplicatesAtomicallyPerOwnerAndKind() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID job1 = UUID.randomUUID();
        UUID job2 = UUID.randomUUID();
        // The active-owner index allows another upload after the previous job reaches VALIDATED.
        repo.createUploadingJob(job1, owner, ImportKind.EXAM, futureExpiry());
        assertThat(repo.markUploaded(job1, owner, ImportKind.EXAM, SHA_A, 512L))
                .isInstanceOf(MarkUploadedResult.Uploaded.class);
        repo.transition(job1, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(job1, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        // Now owner uploads the exact same package again -> UPLOADING allowed, markUploaded hits dedupe
        repo.createUploadingJob(job2, owner, ImportKind.EXAM, futureExpiry());
        var duplicates = runConcurrently(2, i -> repo.markUploaded(job2, owner, ImportKind.EXAM, SHA_A, 512));
        var expected = new MarkUploadedResult.DuplicateOf(job1);
        assertThat(duplicates).containsExactly(expected, expected);
        assertThat(repo.markDuplicate(job2, job1)).isTrue();
        assertThat(repo.findById(job2)).get().satisfies(j -> {
            assertThat(j.state()).isEqualTo(ImportJobState.DUPLICATE);
            assertThat(j.duplicateOf()).isEqualTo(job1);
        });

        // Same sha, different kind -> NOT duplicate
        UUID jobDiffKind = UUID.randomUUID();
        repo.createUploadingJob(jobDiffKind, owner, ImportKind.LESSON, futureExpiry());
        assertThat(repo.markUploaded(jobDiffKind, owner, ImportKind.LESSON, SHA_A, 512L))
                .isInstanceOf(MarkUploadedResult.Uploaded.class);

        // Same sha, different owner -> NOT duplicate
        UUID otherOwner = UUID.randomUUID();
        UUID jobOtherOwner = UUID.randomUUID();
        repo.createUploadingJob(jobOtherOwner, otherOwner, ImportKind.EXAM, futureExpiry());
        assertThat(repo.markUploaded(jobOtherOwner, otherOwner, ImportKind.EXAM, SHA_A, 512L))
                .isInstanceOf(MarkUploadedResult.Uploaded.class);
    }

    @Test
    void concurrentCasTransitionAllowsOnlyOneWinnerAndRejectsInvalidTransitions() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        repo.createUploadingJob(jobId, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobId, owner, ImportKind.EXAM, SHA_B, 256L);

        // Invalid transition rejected before touching DB
        assertThat(repo.transition(jobId, ImportJobState.UPLOADED, ImportJobState.COMMITTED, 1L))
                .isInstanceOf(TransitionResult.InvalidTransition.class);

        List<TransitionResult> results = runConcurrently(4, i ->
                repo.transition(jobId, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L));
        long winners = results.stream().filter(r -> r instanceof TransitionResult.Transitioned).count();
        long conflicts = results.stream().filter(r -> r instanceof TransitionResult.Conflict).count();
        assertThat(winners).isEqualTo(1);
        assertThat(conflicts).isEqualTo(3);

        // Stale version rejected
        assertThat(repo.transition(jobId, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 1L))
                .isInstanceOf(TransitionResult.Conflict.class);
    }

    @Test
    void fencingRejectsStaleWorkerOnRenewLedgerAndCompleteCommit() {
        UUID owner = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        repo.createUploadingJob(jobId, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobId, owner, ImportKind.EXAM, SHA_A, 128L);
        repo.transition(jobId, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(jobId, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        AcquireCommitResult acq1 = repo.acquireCommit(jobId, 3L, 30);
        assertThat(acq1).isInstanceOf(AcquireCommitResult.Acquired.class);
        long fence1 = ((AcquireCommitResult.Acquired) acq1).fenceToken();
        assertThat(fence1).isEqualTo(1L);

        // Simulate lease expiry via DB clock
        jdbc.update("UPDATE import_jobs SET lease_expires_at = now() - interval '10 seconds' WHERE import_id = ?", jobId);
        assertThat(repo.takeOverExpiredCommit(jobId)).isTrue();

        // New worker acquires commit -> fence2 > fence1
        ImportJobRecord afterTakeOver = repo.findById(jobId).orElseThrow();
        AcquireCommitResult acq2 = repo.acquireCommit(jobId, afterTakeOver.version(), 30);
        assertThat(acq2).isInstanceOf(AcquireCommitResult.Acquired.class);
        long fence2 = ((AcquireCommitResult.Acquired) acq2).fenceToken();
        assertThat(fence2).isGreaterThan(fence1);

        // Stale worker (fence1) is rejected on renewLease, ledger upsert, and completeCommit
        assertThat(repo.renewLease(jobId, fence1, 30)).isFalse();
        assertThat(repo.upsertMediaLedger(jobId, "audio/1.mp3", SHA_A, "final-1.mp3",
                ImportMediaState.PLANNED, fence1)).isFalse();
        assertThat(repo.completeCommit(jobId, fence1)).isFalse();

        // New worker (fence2) succeeds
        assertThat(repo.renewLease(jobId, fence2, 30)).isTrue();
        assertThat(repo.upsertMediaLedger(jobId, "audio/1.mp3", SHA_A, "final-1.mp3",
                ImportMediaState.PLANNED, fence2)).isTrue();
        assertThat(repo.completeCommit(jobId, fence2)).isTrue();
    }

    @Test
    void takeOverExpiredCommitVsCompleteCommitRaceIsConsistent() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        repo.createUploadingJob(jobId, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobId, owner, ImportKind.EXAM, SHA_B, 128L);
        repo.transition(jobId, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(jobId, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        AcquireCommitResult.Acquired acq = (AcquireCommitResult.Acquired) repo.acquireCommit(jobId, 3L, 30);
        // Active lease: takeOver must return false
        assertThat(repo.takeOverExpiredCommit(jobId)).isFalse();

        // Expire lease in DB
        jdbc.update("UPDATE import_jobs SET lease_expires_at = now() - interval '5 seconds' WHERE import_id = ?", jobId);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> takeOverFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.takeOverExpiredCommit(jobId);
            });
            Future<Boolean> completeFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.completeCommit(jobId, acq.fenceToken());
            });
            boolean tookOver = takeOverFuture.get(10, TimeUnit.SECONDS);
            boolean completed = completeFuture.get(10, TimeUnit.SECONDS);
            assertThat(tookOver ^ completed).as("Exactly one of takeOver or completeCommit must win").isTrue();

            ImportJobState finalState = repo.findById(jobId).orElseThrow().state();
            assertThat(finalState).isEqualTo(completed ? ImportJobState.COMMITTED : ImportJobState.FAILED_COMMIT);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void checkAndForeignKeyConstraintsRejectInvalidRows() {
        UUID owner = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        repo.createUploadingJob(jobId, owner, ImportKind.EXAM, futureExpiry());

        // Invalid sha256 format
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO import_media_ledger (import_id, ref, sha256, final_name, state, fence_token)
                VALUES (?, 'r1', 'NOT_HEX', 'f1', 'PLANNED', 1)
                """, jobId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Invalid result_kind
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO import_job_results (import_id, position, result_kind, result_id, state)
                VALUES (?, 0, 'INVALID_KIND', ?, 'ACTIVE')
                """, jobId, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Missing FK
        assertThatThrownBy(() -> repo.addResult(
                UUID.randomUUID(), 0, ImportResultKind.QUIZ, UUID.randomUUID(), ImportResultState.ACTIVE))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void transitionRejectsDirectCommittingEdgeWhileAcquireCommitSucceeds() {
        UUID owner = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        repo.createUploadingJob(jobId, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobId, owner, ImportKind.EXAM, SHA_A, 128L);
        repo.transition(jobId, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(jobId, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        assertThat(repo.transition(jobId, ImportJobState.VALIDATED, ImportJobState.COMMITTING, 3L))
                .isInstanceOf(TransitionResult.InvalidTransition.class);
        assertThat(repo.findById(jobId)).get().satisfies(j -> {
            assertThat(j.state()).isEqualTo(ImportJobState.VALIDATED);
            assertThat(j.fenceToken()).isZero();
            assertThat(j.leaseExpiresAt()).isNull();
        });

        AcquireCommitResult acq1 = repo.acquireCommit(jobId, 3L, 30);
        assertThat(acq1).isInstanceOf(AcquireCommitResult.Acquired.class);
        long v4 = ((AcquireCommitResult.Acquired) acq1).newVersion();
        assertThat(repo.failCommit(jobId, ((AcquireCommitResult.Acquired) acq1).fenceToken())).isTrue();

        assertThat(repo.transition(jobId, ImportJobState.FAILED_COMMIT, ImportJobState.COMMITTING, v4 + 1))
                .isInstanceOf(TransitionResult.InvalidTransition.class);
        assertThat(repo.acquireCommit(jobId, v4 + 1, 30))
                .isInstanceOf(AcquireCommitResult.Acquired.class);
    }

    @Test
    void acquireCommitReturnsConflictWhenOwnerHasAnotherActiveJobAndRacesCleanlyWithCreateUploading()
            throws Exception {
        UUID owner = UUID.randomUUID();
        UUID jobA = UUID.randomUUID();
        repo.createUploadingJob(jobA, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobA, owner, ImportKind.EXAM, SHA_A, 128L);
        repo.transition(jobA, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(jobA, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        // (a) Deterministic conflict when job B is UPLOADING
        UUID jobB = UUID.randomUUID();
        assertThat(repo.createUploadingJob(jobB, owner, ImportKind.LESSON, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);
        assertThat(repo.acquireCommit(jobA, 3L, 30))
                .isInstanceOf(AcquireCommitResult.Conflict.class);
        assertThat(repo.findById(jobA)).get().satisfies(j ->
                assertThat(j.state()).isEqualTo(ImportJobState.VALIDATED));

        // Finish jobB, then race acquireCommit(jobA) vs createUploadingJob(owner)
        repo.transition(jobB, ImportJobState.UPLOADING, ImportJobState.FAILED, 0L);
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AcquireCommitResult> commitFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.acquireCommit(jobA, 3L, 30);
            });
            Future<CreateJobResult> createFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repo.createUploadingJob(UUID.randomUUID(), owner, ImportKind.LESSON, futureExpiry());
            });
            boolean commitWon = commitFuture.get(10, TimeUnit.SECONDS) instanceof AcquireCommitResult.Acquired;
            boolean createWon = createFuture.get(10, TimeUnit.SECONDS) instanceof CreateJobResult.Created;
            assertThat(commitWon ^ createWon).as("Exactly one of acquireCommit or createUploadingJob must win").isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void markUploadedRetriesWhenConflictingJobLeavesDedupeIndex() {
        UUID owner = UUID.randomUUID();
        UUID jobA = UUID.randomUUID();
        repo.createUploadingJob(jobA, owner, ImportKind.EXAM, futureExpiry());
        repo.markUploaded(jobA, owner, ImportKind.EXAM, SHA_A, 256L);
        repo.transition(jobA, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1L);
        repo.transition(jobA, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2L);

        UUID jobB = UUID.randomUUID();
        repo.createUploadingJob(jobB, owner, ImportKind.EXAM, futureExpiry());

        // Simulate jobA being cancelled right after jobB hits dedupe index and before lookup
        MarkUploadedResult result = repo.markUploaded(jobB, owner, ImportKind.EXAM, SHA_A, 256L, () ->
                repo.transition(jobA, ImportJobState.VALIDATED, ImportJobState.CANCELLED, 3L));
        assertThat(result).isInstanceOf(MarkUploadedResult.Uploaded.class);
        assertThat(repo.findById(jobB)).get().satisfies(j ->
                assertThat(j.state()).isEqualTo(ImportJobState.UPLOADED));
    }

    @Test
    void dedupeLookupNeverReturnsTheCandidateAsItsOwnDuplicate() {
        UUID owner = UUID.randomUUID();
        UUID original = createValidated(owner);
        UUID candidate = createUploading(owner);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            var result = repo.markUploaded(candidate, owner, ImportKind.EXAM, SHA_A, 128,
                    () -> CompletableFuture.runAsync(() -> {
                        assertThat(repo.transition(original, ImportJobState.VALIDATED, ImportJobState.CANCELLED, 3))
                                .isInstanceOf(TransitionResult.Transitioned.class);
                        assertThat(repo.markUploaded(candidate, owner, ImportKind.EXAM, SHA_A, 128))
                                .isInstanceOf(MarkUploadedResult.Uploaded.class);
                    }, worker).orTimeout(5, TimeUnit.SECONDS).join());
            assertThat(result).isInstanceOf(MarkUploadedResult.NotUpdated.class);
            assertThat(repo.findById(candidate).orElseThrow().state()).isEqualTo(ImportJobState.UPLOADED);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void upsertMediaLedgerLocksJobRowAndRejectsStaleWorkerDuringConcurrentTakeOver() throws Exception {
        UUID job = createValidated(UUID.randomUUID());
        var original = (AcquireCommitResult.Acquired) repo.acquireCommit(job, 3, 30);
        String ref = "audio/race.mp3";
        assertThat(repo.upsertMediaLedger(job, ref, SHA_A, "original.mp3",
                ImportMediaState.PLANNED, original.fenceToken())).isTrue();
        jdbc.update("UPDATE import_jobs SET lease_expires_at = now() - interval '10 seconds' WHERE import_id = ?", job);

        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        CompletableFuture<Integer> stalePid = new CompletableFuture<>();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> staleWrite = transaction.execute(status -> {
                jdbc.queryForList("SELECT import_id FROM import_jobs WHERE import_id = ? FOR UPDATE", UUID.class, job);
                jdbc.queryForList("""
                        SELECT import_id FROM import_media_ledger WHERE import_id = ? AND ref = ? FOR UPDATE
                        """, UUID.class, job, ref);
                Future<Boolean> pendingWrite = pool.submit(() -> transaction.execute(staleStatus -> {
                    stalePid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return repo.upsertMediaLedger(job, ref, SHA_A, "stale.mp3",
                            ImportMediaState.ABANDONED, original.fenceToken());
                }));
                awaitBlockedWriter(stalePid, jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                assertThat(repo.takeOverExpiredCommit(job)).isTrue();
                long version = repo.findById(job).orElseThrow().version();
                var replacement = (AcquireCommitResult.Acquired) repo.acquireCommit(job, version, 30);
                assertThat(repo.upsertMediaLedger(job, ref, SHA_B, "fresh.mp3",
                        ImportMediaState.MOVED, replacement.fenceToken())).isTrue();
                return pendingWrite;
            });
            assertThat(staleWrite.get(10, TimeUnit.SECONDS)).isFalse();
        } finally {
            pool.shutdownNow();
        }

        long currentFence = repo.findById(job).orElseThrow().fenceToken();
        assertThat(currentFence).isGreaterThan(original.fenceToken());
        assertThat(repo.listMediaLedger(job)).singleElement().satisfies(entry -> {
            assertThat(entry.finalName()).isEqualTo("fresh.mp3");
            assertThat(entry.state()).isEqualTo(ImportMediaState.MOVED);
            assertThat(entry.fenceToken()).isEqualTo(currentFence);
        });
    }

    private static void awaitBlockedWriter(CompletableFuture<Integer> writerPid, int blockerPid) {
        int writer = writerPid.orTimeout(5, TimeUnit.SECONDS).join();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))",
                    Boolean.class, blockerPid, writer))) {
                return;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Expected the stale ledger write to wait for the transaction holding the job");
    }

    @Test
    void repeatedSlotClaimLeavesCapacityForAnotherJob() {
        repo.ensureSlots(2);
        UUID first = createUploading(UUID.randomUUID());
        UUID second = createUploading(UUID.randomUUID());
        try {
            assertThat(repo.claimSlot(first)).isTrue();
            assertThat(repo.claimSlot(first)).isTrue();
            assertThat(repo.claimSlot(second)).isTrue();
            assertThat(countSlots(first)).isEqualTo(1);
            assertThat(countSlots(second)).isEqualTo(1);
        } finally {
            repo.releaseSlot(first);
            repo.releaseSlot(second);
        }
    }

    @Test
    void concurrentClaimsForSameImportShareOneSlot() throws Exception {
        repo.ensureSlots(2);
        UUID job = createUploading(UUID.randomUUID());
        try {
            assertThat(runConcurrently(2, i -> repo.claimSlot(job))).containsExactly(true, true);
            assertThat(countSlots(job)).isEqualTo(1);
        } finally {
            repo.releaseSlot(job);
        }
    }

    @Test
    void databaseRejectsAssigningOneImportToMultipleSlots() {
        repo.ensureSlots(2);
        UUID job = createUploading(UUID.randomUUID());
        assertThat(repo.claimSlot(job)).isTrue();
        try {
            assertThatThrownBy(() -> jdbc.update("UPDATE import_slots SET import_id = ? WHERE slot_id = 2", job))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("import_slots_import_uidx");
        } finally {
            repo.releaseSlot(job);
        }
    }

    @Test
    void genericTransitionCannotBypassUploadMetadata() {
        UUID owner = UUID.randomUUID();
        UUID job = createUploading(owner);
        for (ImportJobState target : List.of(ImportJobState.UPLOADED, ImportJobState.DUPLICATE)) {
            assertThat(repo.transition(job, ImportJobState.UPLOADING, target, 0))
                    .isInstanceOf(TransitionResult.InvalidTransition.class);
            assertThat(repo.findById(job)).get().satisfies(row -> {
                assertThat(row.state()).isEqualTo(ImportJobState.UPLOADING);
                assertThat(row.version()).isZero();
                assertThat(row.packageSha256()).isNull();
                assertThat(row.packageBytes()).isNull();
                assertThat(row.duplicateOf()).isNull();
            });
        }
        assertThat(repo.markUploaded(job, owner, ImportKind.EXAM, SHA_A, 128))
                .isInstanceOf(MarkUploadedResult.Uploaded.class);
        assertThat(repo.findById(job)).get().satisfies(row -> {
            assertThat(row.state()).isEqualTo(ImportJobState.UPLOADED);
            assertThat(row.packageSha256()).isEqualTo(SHA_A);
            assertThat(row.packageBytes()).isEqualTo(128L);
        });
    }

    @Test
    void databaseRequiresMetadataForUploadValidationAndDuplicateStates() {
        UUID job = createUploading(UUID.randomUUID());
        for (String state : List.of("UPLOADED", "VALIDATING", "VALIDATED", "REJECTED")) {
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE import_jobs SET state = ?, package_bytes = 128 WHERE import_id = ?", state, job))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("import_jobs_package_required_chk");
        }
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE import_jobs SET state = 'UPLOADED', package_sha256 = ? WHERE import_id = ?", SHA_A, job))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("import_jobs_package_required_chk");
        assertThatThrownBy(() -> jdbc.update("UPDATE import_jobs SET state = 'DUPLICATE' WHERE import_id = ?", job))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("import_jobs_duplicate_required_chk");
    }

    @Test
    void dedupeConflictPreservesOuterTransaction() {
        UUID owner = UUID.randomUUID();
        UUID existing = createValidated(owner);
        UUID candidate = createUploading(owner);
        assertOuterTransactionCommits(() -> {
            assertThat(repo.markUploaded(candidate, owner, ImportKind.EXAM, SHA_A, 128))
                    .isEqualTo(new MarkUploadedResult.DuplicateOf(existing));
            assertThat(repo.markDuplicate(candidate, existing)).isTrue();
        });
        assertThat(repo.findById(candidate).orElseThrow().duplicateOf()).isEqualTo(existing);
    }

    @Test
    void activeLimitPreservesOuterTransaction() {
        UUID owner = UUID.randomUUID();
        UUID active = createUploading(owner);
        UUID candidate = UUID.randomUUID();
        assertOuterTransactionCommits(() -> assertThat(
                repo.createUploadingJob(candidate, owner, ImportKind.EXAM, futureExpiry()))
                .isInstanceOf(CreateJobResult.ActiveLimit.class));
        assertThat(repo.findById(active)).isPresent();
        assertThat(repo.findById(candidate)).isEmpty();
    }

    @Test
    void acquireCommitConflictPreservesOuterTransaction() {
        UUID owner = UUID.randomUUID();
        UUID validated = createValidated(owner);
        createUploading(owner);
        assertOuterTransactionCommits(() -> assertThat(repo.acquireCommit(validated, 3, 30))
                .isInstanceOf(AcquireCommitResult.Conflict.class));
        assertThat(repo.findById(validated)).get().satisfies(row -> {
            assertThat(row.state()).isEqualTo(ImportJobState.VALIDATED);
            assertThat(row.fenceToken()).isZero();
            assertThat(row.leaseExpiresAt()).isNull();
        });
    }

    @Test
    void genericTransitionCannotLeaveCommittingWithoutFence() {
        UUID job = createValidated(UUID.randomUUID());
        var acquired = (AcquireCommitResult.Acquired) repo.acquireCommit(job, 3, 30);
        for (ImportJobState target : List.of(ImportJobState.COMMITTED, ImportJobState.FAILED_COMMIT)) {
            assertThat(repo.transition(job, ImportJobState.COMMITTING, target, acquired.newVersion()))
                    .isInstanceOf(TransitionResult.InvalidTransition.class);
        }
        assertThat(repo.failCommit(job, acquired.fenceToken() - 1)).isFalse();
        assertThat(repo.findById(job).orElseThrow().state()).isEqualTo(ImportJobState.COMMITTING);
        assertThat(repo.failCommit(job, acquired.fenceToken())).isTrue();
        assertThat(repo.findById(job).orElseThrow().state()).isEqualTo(ImportJobState.FAILED_COMMIT);
    }

    @Test
    void uploadAndDuplicateCannotUseAnotherOwnersJob() {
        UUID owner = UUID.randomUUID();
        UUID existing = createValidated(owner);
        UUID candidate = createUploading(UUID.randomUUID());
        assertThat(repo.markUploaded(candidate, owner, ImportKind.EXAM, SHA_A, 128))
                .isInstanceOf(MarkUploadedResult.NotUpdated.class);
        assertThat(repo.markDuplicate(candidate, existing)).isFalse();
        assertThat(repo.markDuplicate(candidate, candidate)).isFalse();
        assertThat(repo.findById(candidate).orElseThrow().state()).isEqualTo(ImportJobState.UPLOADING);
    }

    private static int countSlots(UUID job) {
        return jdbc.queryForObject("SELECT count(*) FROM import_slots WHERE import_id = ?", Integer.class, job);
    }

    private static void assertOuterTransactionCommits(Runnable conflict) {
        UUID marker = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
            conflict.run();
            assertThat(repo.createUploadingJob(marker, UUID.randomUUID(), ImportKind.EXAM, futureExpiry()))
                    .isInstanceOf(CreateJobResult.Created.class);
        });
        assertThat(repo.findById(marker)).isPresent();
    }

    private static UUID createUploading(UUID owner) {
        UUID job = UUID.randomUUID();
        assertThat(repo.createUploadingJob(job, owner, ImportKind.EXAM, futureExpiry()))
                .isInstanceOf(CreateJobResult.Created.class);
        return job;
    }

    private static UUID createValidated(UUID owner) {
        UUID job = createUploading(owner);
        assertThat(repo.markUploaded(job, owner, ImportKind.EXAM, SHA_A, 128))
                .isInstanceOf(MarkUploadedResult.Uploaded.class);
        assertThat(repo.transition(job, ImportJobState.UPLOADED, ImportJobState.VALIDATING, 1))
                .isInstanceOf(TransitionResult.Transitioned.class);
        assertThat(repo.transition(job, ImportJobState.VALIDATING, ImportJobState.VALIDATED, 2))
                .isInstanceOf(TransitionResult.Transitioned.class);
        return job;
    }

    private static <T> List<T> runConcurrently(int threads, java.util.function.IntFunction<T> task) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<T>> callables = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                callables.add(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return task.apply(idx);
                });
            }
            List<Future<T>> futures = pool.invokeAll(callables);
            List<T> results = new ArrayList<>(threads);
            for (Future<T> f : futures) {
                results.add(f.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
