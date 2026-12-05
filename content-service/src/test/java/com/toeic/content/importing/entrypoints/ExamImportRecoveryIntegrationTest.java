package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportMediaState;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.service.ExamImportCancellation;
import com.toeic.content.importing.service.ExamImportFaultFixture;
import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamImportSweeper;
import com.toeic.content.importing.service.ImportServiceResult.CommitResult;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Import(ImportControllerIntegrationTest.TestRegistryConfig.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ExamImportRecoveryIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ImportControllerIntegrationTest.properties(registry, tempStagingDir);
        registry.add("import.exam.lease-seconds", () -> "1");
        registry.add("import.exam.sweeper-enabled", () -> "false");
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ExamImportService importService;

    @Autowired
    private JdbcImportJobRepository jobs;

    @Autowired
    private ExamImportSweeper sweeper;

    @Autowired
    private ExamImportReconciler reconciler;

    @Autowired
    private ExamImportCancellation cancellation;

    @Test
    void leaseRenewalExtendsLeaseWhileCommitterIsRunning() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);

        var acquired = new CountDownLatch(1);
        var renewed = new CountDownLatch(1);
        try (var hook = ExamImportFaultFixture.install(importService, step -> {
            if ("before_c2".equals(step)) {
                acquired.countDown();
                try {
                    if (!renewed.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for lease renewal");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        }); var executor = Executors.newSingleThreadExecutor()) {
            var future = executor.submit(() -> importService.commit(owner, jobId));
            assertThat(acquired.await(10, TimeUnit.SECONDS)).isTrue();

            OffsetDateTime initialLease = jobs.findById(jobId).orElseThrow().leaseExpiresAt();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            OffsetDateTime currentLease = initialLease;
            while (System.nanoTime() < deadline) {
                currentLease = jobs.findById(jobId).orElseThrow().leaseExpiresAt();
                if (currentLease != null && initialLease != null && currentLease.isAfter(initialLease)) {
                    break;
                }
                Thread.sleep(50);
            }
            assertThat(currentLease).isAfter(initialLease);
            renewed.countDown();

            assertThat(future.get(15, TimeUnit.SECONDS)).isInstanceOf(CommitResult.Committed.class);
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner)).isEqualTo(1);
    }

    @Test
    void renewLeaseRejectsExpiredLeaseEvenBeforeSweeperRuns() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);

        var claim = (JdbcImportJobRepository.AcquireCommitResult.Acquired)
                jobs.acquireCommit(jobId, jobs.findById(jobId).orElseThrow().version(), 300);
        jdbcTemplate.update(
                "UPDATE import_jobs SET lease_expires_at = now() - interval '2 seconds' WHERE import_id = ?",
                jobId);

        assertThat(jobs.renewLease(jobId, claim.fenceToken(), 300)).isFalse();
        assertThat(jobs.completeCommit(jobId, claim.fenceToken())).isFalse();
        assertThat(jobs.findById(jobId).orElseThrow().state()).isEqualTo(ImportJobState.COMMITTING);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner)).isZero();
    }

    @RepeatedTest(5)
    void sweeperVsLateRenewalConcurrentRaceNeverRevivesExpiredLease() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);

        var claim = (JdbcImportJobRepository.AcquireCommitResult.Acquired)
                jobs.acquireCommit(jobId, jobs.findById(jobId).orElseThrow().version(), 1);
        jdbcTemplate.update(
                "UPDATE import_jobs SET lease_expires_at = now() - interval '2 seconds' WHERE import_id = ?",
                jobId);

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var sweepFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return sweeper.sweep();
            });
            var renewFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return jobs.renewLease(jobId, claim.fenceToken(), 300);
            });
            sweepFuture.get(20, TimeUnit.SECONDS);
            assertThat(renewFuture.get(20, TimeUnit.SECONDS)).isFalse();
        }

        assertThat(jobs.completeCommit(jobId, claim.fenceToken())).isFalse();
        assertThat(jobs.findById(jobId).orElseThrow().state()).isEqualTo(ImportJobState.FAILED_COMMIT);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner)).isZero();
    }

    @Test
    void leaseRenewalFailureStopsCommitterBeforeC2() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);
        var beforeCounts = domainCounts();

        var acquired = new CountDownLatch(1);
        var releaseWorker = new CountDownLatch(1);
        var c2Reached = new AtomicBoolean(false);
        try (var hook = ExamImportFaultFixture.install(importService, step -> {
            if ("after_acquire_commit".equals(step)) {
                acquired.countDown();
                try {
                    if (!releaseWorker.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for lease loss");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            } else if ("after_commit_quiz".equals(step) || "before_complete_commit".equals(step)) {
                c2Reached.set(true);
            }
        }); var executor = Executors.newSingleThreadExecutor()) {
            var future = executor.submit(() -> importService.commit(owner, jobId));
            assertThat(acquired.await(10, TimeUnit.SECONDS)).isTrue();

            // Expire lease in DB and let sweeper take over -> fence_token increments, state = FAILED_COMMIT.
            jdbcTemplate.update(
                    "UPDATE import_jobs SET lease_expires_at = now() - interval '2 seconds' WHERE import_id = ?",
                    jobId);
            assertThat(sweeper.sweep().takenOverCommits()).isGreaterThanOrEqualTo(1);
            assertThat(jobs.findById(jobId).orElseThrow().state()).isEqualTo(ImportJobState.FAILED_COMMIT);

            // Wait longer than leaseSeconds/3 (~333ms) so renewLease runs, observes 0 rows, and sets leaseLost.
            Thread.sleep(550);
            releaseWorker.countDown();

            CommitResult result = future.get(15, TimeUnit.SECONDS);
            assertThat(result).isInstanceOf(CommitResult.Failure.class);
        }

        assertThat(c2Reached.get()).isFalse();
        assertThat(domainCounts()).isEqualTo(beforeCounts);
        assertThat(jobs.findById(jobId).orElseThrow().state()).isEqualTo(ImportJobState.FAILED_COMMIT);

        // Retry commit succeeds cleanly with exactly 1 quiz.
        assertThat(importService.commit(owner, jobId)).isInstanceOf(CommitResult.Committed.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner)).isEqualTo(1);
    }

    @Test
    void crashInUploadingUploadedValidatingIsExpiredCleanedAndAllowsReupload() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        byte[] zipBytes = examFile();

        // Create a real job first so we have a valid sha256/bytes, then test all 3 pre-validated states.
        UUID uploadingId = UUID.randomUUID();
        UUID uploadedId = UUID.randomUUID();
        UUID validatingId = UUID.randomUUID();
        String dummySha = "a".repeat(64);

        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, expires_at)
                VALUES (?, 'EXAM', ?, 'UPLOADING', now() - interval '10 seconds')
                """, uploadingId, UUID.randomUUID());
        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'UPLOADED', ?, ?, now() - interval '10 seconds')
                """, uploadedId, UUID.randomUUID(), dummySha, zipBytes.length);
        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'VALIDATING', ?, ?, now() - interval '10 seconds')
                """, validatingId, owner, com.toeic.content.importing.core.Sha256.digest(new java.io.ByteArrayInputStream(zipBytes)).sha256(), zipBytes.length);

        // Simulate occupied slots and leftover staging files from crashes.
        jobs.ensureSlots(3);
        jobs.claimSlot(uploadingId);
        jobs.claimSlot(uploadedId);
        jobs.claimSlot(validatingId);
        Files.createDirectories(tempStagingDir.resolve(uploadingId.toString()));
        Files.writeString(tempStagingDir.resolve(uploadingId.toString()).resolve("package.zip.part"), "partial");
        Files.createDirectories(tempStagingDir.resolve(uploadedId.toString()));
        Files.writeString(tempStagingDir.resolve(uploadedId.toString()).resolve("package.zip"), "zip");
        Files.createDirectories(tempStagingDir.resolve(validatingId.toString()));
        Files.writeString(tempStagingDir.resolve(validatingId.toString()).resolve("package.zip"), "zip");

        var scheduler = new ExamImportRecoveryScheduler(sweeper, reconciler);
        scheduler.recoverOnStartup();

        for (UUID id : List.of(uploadingId, uploadedId, validatingId)) {
            assertThat(jobs.findById(id).orElseThrow().state()).isEqualTo(ImportJobState.EXPIRED);
            assertThat(tempStagingDir.resolve(id.toString())).doesNotExist();
            Integer heldSlots = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM import_slots WHERE import_id = ?", Integer.class, id);
            assertThat(heldSlots).isZero();
        }

        // Same owner can re-upload the exact same package after VALIDATING expired (dedupe released).
        UUID newJobId = uploadValidatedExam(mvc, owner, zipBytes);
        assertThat(newJobId).isNotEqualTo(validatingId);
    }

    @Test
    void crashInValidatedAndFailedCommitExpiresAndMarksLedgerAbandoned() throws Exception {
        UUID validatedId = UUID.randomUUID();
        UUID failedCommitId = UUID.randomUUID();
        String sha = "b".repeat(64);

        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'VALIDATED', ?, 10, now() - interval '5 seconds')
                """, validatedId, UUID.randomUUID(), sha);
        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256, package_bytes, fence_token, expires_at)
                VALUES (?, 'EXAM', ?, 'FAILED_COMMIT', ?, 10, 1, now() - interval '5 seconds')
                """, failedCommitId, UUID.randomUUID(), sha);

        jdbcTemplate.update("""
                INSERT INTO import_media_ledger (import_id, ref, sha256, final_name, state, fence_token)
                VALUES (?, 'img/a.png', ?, 'a.png', 'PLANNED', 1),
                       (?, 'img/b.png', ?, 'b.png', 'MOVED', 1),
                       (?, 'img/ref.png', ?, 'ref.png', 'REFERENCED', 1)
                """, failedCommitId, sha, failedCommitId, sha, failedCommitId, sha);

        Files.createDirectories(tempStagingDir.resolve(validatedId.toString()));
        Files.createDirectories(tempStagingDir.resolve(failedCommitId.toString()));

        ExamImportSweeper.SweepResult result = sweeper.sweep();
        assertThat(result.expiredJobs()).isGreaterThanOrEqualTo(2);
        assertThat(jobs.findById(validatedId).orElseThrow().state()).isEqualTo(ImportJobState.EXPIRED);
        assertThat(jobs.findById(failedCommitId).orElseThrow().state()).isEqualTo(ImportJobState.EXPIRED);
        assertThat(tempStagingDir.resolve(validatedId.toString())).doesNotExist();
        assertThat(tempStagingDir.resolve(failedCommitId.toString())).doesNotExist();

        var ledgerStates = jobs.listMediaLedger(failedCommitId).stream()
                .collect(Collectors.toMap(r -> r.ref(), r -> r.state()));
        assertThat(ledgerStates.get("img/a.png")).isEqualTo(ImportMediaState.ABANDONED);
        assertThat(ledgerStates.get("img/b.png")).isEqualTo(ImportMediaState.ABANDONED);
        // REFERENCED must NEVER be altered or deleted.
        assertThat(ledgerStates.get("img/ref.png")).isEqualTo(ImportMediaState.REFERENCED);
    }

    @Test
    void crashInCommittingAndAfterC2BeforeC3RecoverCleanlyOnRestart() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();

        // 1. Crash during COMMITTING before C2 -> restart sweeper -> FAILED_COMMIT -> retry succeeds with 1 quiz.
        UUID owner1 = UUID.randomUUID();
        UUID job1 = uploadValidatedExam(mvc, owner1);
        var before1 = domainCounts();
        var claim = (JdbcImportJobRepository.AcquireCommitResult.Acquired)
                jobs.acquireCommit(job1, jobs.findById(job1).orElseThrow().version(), 1);
        assertThat(claim.fenceToken()).isEqualTo(1L);
        jdbcTemplate.update(
                "UPDATE import_jobs SET lease_expires_at = now() - interval '2 seconds' WHERE import_id = ?", job1);

        new ExamImportRecoveryScheduler(sweeper, reconciler).recoverOnStartup();
        assertThat(jobs.findById(job1).orElseThrow().state()).isEqualTo(ImportJobState.FAILED_COMMIT);
        assertThat(domainCounts()).isEqualTo(before1);
        assertThat(tempStagingDir.resolve(job1.toString())).exists();

        assertThat(importService.commit(owner1, job1)).isInstanceOf(CommitResult.Committed.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner1)).isEqualTo(1);

        // 2. Crash after C2 before C3 cleanup -> staging remains -> sweeper cleans staging while preserving quiz.
        UUID owner2 = UUID.randomUUID();
        UUID job2 = uploadValidatedExam(mvc, owner2);
        try (var hook = ExamImportFaultFixture.install(importService, step -> {
            if ("after_commit_before_cleanup".equals(step)) {
                throw new IllegalStateException("Simulated crash before C3");
            }
        })) {
            assertThat(importService.commit(owner2, job2)).isInstanceOf(CommitResult.Committed.class);
        }
        assertThat(jobs.findById(job2).orElseThrow().state()).isEqualTo(ImportJobState.COMMITTED);
        assertThat(tempStagingDir.resolve(job2.toString())).exists();

        sweeper.sweep();
        assertThat(tempStagingDir.resolve(job2.toString())).doesNotExist();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner2)).isEqualTo(1);
    }

    @Test
    void sweeperIsIdempotentAndDoesNotTouchActiveLeaseOrOtherJobsOrQuizzes() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID activeCommitOwner = UUID.randomUUID();
        UUID activeCommitJob = uploadValidatedExam(mvc, activeCommitOwner);
        jobs.acquireCommit(activeCommitJob, jobs.findById(activeCommitJob).orElseThrow().version(), 300);

        UUID otherOwner = UUID.randomUUID();
        UUID unexpiredValidatedJob = uploadValidatedExam(mvc, otherOwner);

        UUID committedOwner = UUID.randomUUID();
        UUID committedJob = uploadValidatedExam(mvc, committedOwner);
        assertThat(importService.commit(committedOwner, committedJob)).isInstanceOf(CommitResult.Committed.class);

        UUID expiredOwner = UUID.randomUUID();
        UUID expiredJob = uploadValidatedExam(mvc, expiredOwner);
        jdbcTemplate.update(
                "UPDATE import_jobs SET expires_at = now() - interval '10 seconds' WHERE import_id = ?", expiredJob);

        // Run sweeper multiple times to verify idempotency.
        ExamImportSweeper.SweepResult first = sweeper.sweep();
        ExamImportSweeper.SweepResult second = sweeper.sweep();
        ExamImportSweeper.SweepResult third = sweeper.sweep();

        assertThat(first.expiredJobs()).isGreaterThanOrEqualTo(1);
        assertThat(second).isEqualTo(new ExamImportSweeper.SweepResult(0, 0, 0, 0));
        assertThat(third).isEqualTo(new ExamImportSweeper.SweepResult(0, 0, 0, 0));

        assertThat(jobs.findById(activeCommitJob).orElseThrow().state()).isEqualTo(ImportJobState.COMMITTING);
        assertThat(tempStagingDir.resolve(activeCommitJob.toString())).exists();

        assertThat(jobs.findById(unexpiredValidatedJob).orElseThrow().state()).isEqualTo(ImportJobState.VALIDATED);
        assertThat(tempStagingDir.resolve(unexpiredValidatedJob.toString())).exists();

        assertThat(jobs.findById(committedJob).orElseThrow().state()).isEqualTo(ImportJobState.COMMITTED);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, committedOwner))
                .isEqualTo(1);

        assertThat(jobs.findById(expiredJob).orElseThrow().state()).isEqualTo(ImportJobState.EXPIRED);
        assertThat(tempStagingDir.resolve(expiredJob.toString())).doesNotExist();
    }

    @RepeatedTest(5)
    void sweeperVsCommitConcurrentRaceProducesSingleWinnerAndOneQuiz() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);

        jobs.acquireCommit(jobId, jobs.findById(jobId).orElseThrow().version(), 1);
        jdbcTemplate.update(
                "UPDATE import_jobs SET lease_expires_at = now() - interval '2 seconds' WHERE import_id = ?", jobId);

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var sweepFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return sweeper.sweep();
            });
            var commitFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return importService.commit(owner, jobId);
            });
            sweepFuture.get(20, TimeUnit.SECONDS);
            CommitResult commitResult = commitFuture.get(20, TimeUnit.SECONDS);

            ImportJobState stateAfterRace = jobs.findById(jobId).orElseThrow().state();
            assertThat(stateAfterRace).isIn(ImportJobState.COMMITTED, ImportJobState.FAILED_COMMIT);
            if (stateAfterRace == ImportJobState.FAILED_COMMIT) {
                assertThat(commitResult).isInstanceOf(CommitResult.Failure.class);
                assertThat(importService.commit(owner, jobId)).isInstanceOf(CommitResult.Committed.class);
            } else {
                assertThat(commitResult).isInstanceOf(CommitResult.Committed.class);
            }
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner)).isEqualTo(1);
    }

    @RepeatedTest(5)
    void sweeperVsCancelConcurrentRaceHasSingleTerminalWinner() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        UUID jobId = uploadValidatedExam(mvc, owner);
        jdbcTemplate.update(
                "UPDATE import_jobs SET expires_at = now() - interval '2 seconds' WHERE import_id = ?", jobId);

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var sweepFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return sweeper.sweep();
            });
            var cancelFuture = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return cancellation.cancel(owner, jobId);
            });
            sweepFuture.get(20, TimeUnit.SECONDS);
            cancelFuture.get(20, TimeUnit.SECONDS);
        }

        ImportJobState finalState = jobs.findById(jobId).orElseThrow().state();
        assertThat(finalState).isIn(ImportJobState.EXPIRED, ImportJobState.CANCELLED);
        assertThat(tempStagingDir.resolve(jobId.toString())).doesNotExist();
    }

    @Test
    void reconcileIsReadOnlyAndDetectsStagingJobsAndLedgerAnomalies() throws Exception {
        // 1. Orphan staging dir with no DB job + non-UUID entry + terminal COMMITTED job with leftover staging.
        UUID missingJobDir = UUID.randomUUID();
        Files.createDirectories(tempStagingDir.resolve(missingJobDir.toString()));
        Path strayFile = tempStagingDir.resolve("stray-temp-file.tmp");
        Files.writeString(strayFile, "stray");

        // 2. COMMITTING job past lease_expires_at.
        UUID expiredCommittingJob = UUID.randomUUID();
        String sha = "c".repeat(64);
        jdbcTemplate.update("""
                INSERT INTO import_jobs (
                    import_id, kind, owner_user_id, state, package_sha256, package_bytes,
                    fence_token, lease_expires_at, expires_at
                ) VALUES (?, 'EXAM', ?, 'COMMITTING', ?, 10, 1, now() - interval '5 seconds', now() + interval '1 hour')
                """, expiredCommittingJob, UUID.randomUUID(), sha);

        // 3. COMMITTED job missing import_job_results/provenance + leftover staging dir.
        UUID brokenCommittedJob = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO import_jobs (
                    import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at
                ) VALUES (?, 'EXAM', ?, 'COMMITTED', ?, 10, now() + interval '1 hour')
                """, brokenCommittedJob, UUID.randomUUID(), sha);
        Files.createDirectories(tempStagingDir.resolve(brokenCommittedJob.toString()));

        // 4. Ledger MOVED on a terminal EXPIRED job.
        UUID expiredWithMovedLedger = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO import_jobs (
                    import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at
                ) VALUES (?, 'EXAM', ?, 'EXPIRED', ?, 10, now() - interval '1 hour')
                """, expiredWithMovedLedger, UUID.randomUUID(), sha);
        jdbcTemplate.update("""
                INSERT INTO import_media_ledger (import_id, ref, sha256, final_name, state, fence_token)
                VALUES (?, 'audio/orphan.mp3', ?, 'orphan.mp3', 'MOVED', 1)
                """, expiredWithMovedLedger, sha);

        List<Integer> countsBefore = allTableCounts();
        Set<String> stagingEntriesBefore;
        try (var stream = Files.list(tempStagingDir)) {
            stagingEntriesBefore = stream.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        }

        ExamImportReconciler.ReconcileReport report = reconciler.reconcile();

        assertThat(report.isClean()).isFalse();
        assertThat(report.orphanStaging())
                .anyMatch(e -> missingJobDir.equals(e.importId()) && "MISSING_JOB".equals(e.reason()))
                .anyMatch(e -> "stray-temp-file.tmp".equals(e.entryName()) && "NON_JOB_ENTRY".equals(e.reason()))
                .anyMatch(e -> brokenCommittedJob.equals(e.importId()) && "TERMINAL_JOB_COMMITTED".equals(e.reason()));
        assertThat(report.expiredLeaseCommitting()).contains(expiredCommittingJob);
        assertThat(report.committedMissingOutputs()).contains(brokenCommittedJob);
        assertThat(report.unreferencedMovedMedia())
                .anyMatch(m -> expiredWithMovedLedger.equals(m.importId()) && "audio/orphan.mp3".equals(m.ref()));

        // Verify zero mutations to DB or filesystem.
        assertThat(allTableCounts()).isEqualTo(countsBefore);
        Set<String> stagingEntriesAfter;
        try (var stream = Files.list(tempStagingDir)) {
            stagingEntriesAfter = stream.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        }
        assertThat(stagingEntriesAfter).isEqualTo(stagingEntriesBefore);
        assertThat(Files.exists(strayFile)).isTrue();
    }

    @Test
    void findJobStatesByIdsAndTerminalIdsHandleMoreThan65535UuidsWithoutExceedingPgLimit() {
        UUID validatedJob = UUID.randomUUID();
        UUID committedJob = UUID.randomUUID();
        String sha = "e".repeat(64);
        jdbcTemplate.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'VALIDATED', ?, 10, now() + interval '1 hour'),
                       (?, 'EXAM', ?, 'COMMITTED', ?, 10, now() + interval '1 hour')
                """, validatedJob, UUID.randomUUID(), sha, committedJob, UUID.randomUUID(), sha);

        // Build 70,000 UUIDs (> pgJDBC 65,535 bind parameter limit), placing real IDs at start and tail.
        List<UUID> ids = new java.util.ArrayList<>(70_000);
        ids.add(validatedJob);
        for (int i = 0; i < 69_998; i++) {
            ids.add(UUID.randomUUID());
        }
        ids.add(committedJob);

        var states = jobs.findJobStatesByIds(ids);
        assertThat(states).containsEntry(validatedJob, ImportJobState.VALIDATED);
        assertThat(states).containsEntry(committedJob, ImportJobState.COMMITTED);
        assertThat(states).hasSize(2);

        var terminalIds = jobs.findTerminalJobIds(ids);
        assertThat(terminalIds).containsExactly(committedJob);

        // Exact batch boundary checks (1000 and 1001).
        List<UUID> boundary1000 = new java.util.ArrayList<>(ids.subList(0, 999));
        boundary1000.add(committedJob);
        assertThat(jobs.findJobStatesByIds(boundary1000)).hasSize(2);

        List<UUID> boundary1001 = new java.util.ArrayList<>(boundary1000);
        boundary1001.add(UUID.randomUUID());
        assertThat(jobs.findJobStatesByIds(boundary1001)).hasSize(2);
    }

    private List<Integer> domainCounts() {
        return List.of("toeic_quizzes", "toeic_questions", "content_provenance", "import_job_results").stream()
                .map(table -> jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class))
                .toList();
    }

    private List<Integer> allTableCounts() {
        return List.of(
                        "import_jobs",
                        "import_job_results",
                        "import_media_ledger",
                        "import_slots",
                        "toeic_quizzes",
                        "content_provenance")
                .stream()
                .map(table -> jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class))
                .toList();
    }

    private UUID uploadValidatedExam(MockMvc mvc, UUID owner) throws Exception {
        return uploadValidatedExam(mvc, owner, examFile());
    }

    private UUID uploadValidatedExam(MockMvc mvc, UUID owner, byte[] zipBytes) throws Exception {
        jdbcTemplate.update("""
                INSERT INTO content_sources (source_id, name, kind, url, revision, retrieved_at, license_spdx,
                    license_text_sha256, attribution, approval_ref, approved_at)
                VALUES ('synthetic-test-source@1', 'Synthetic test', 'SYNTHETIC_TEST',
                    'https://example.invalid/synthetic', '1', now(), 'CC-BY-4.0',
                    repeat('a', 64), 'Synthetic test', 'TEST-APPROVAL-1', now())
                ON CONFLICT DO NOTHING
                """);
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        var file = new MockMultipartFile("file", "exam.zip", "application/zip", zipBytes);
        String body = mvc.perform(multipart("/ms/v1/contents/imports")
                        .file(file)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        var root = objectMapper.readTree(body);
        assertThat(root.get("state").asText()).isEqualTo("VALIDATED");
        return UUID.fromString(root.get("importId").asText());
    }

    private static byte[] examFile() throws Exception {
        return ImportControllerIntegrationTest.buildSyntheticExamZip("SECRETANSWER-" + UUID.randomUUID());
    }
}
