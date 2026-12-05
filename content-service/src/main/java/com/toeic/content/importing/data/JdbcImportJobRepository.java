package com.toeic.content.importing.data;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.core.ImportMediaState;
import com.toeic.content.importing.core.ImportResultKind;
import com.toeic.content.importing.core.ImportResultState;
import com.toeic.content.importing.core.ImportStateMachine;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class JdbcImportJobRepository {
    private static final String SELECT_JOB_COLUMNS = """
            import_id, kind, owner_user_id, state, package_sha256, package_bytes,
            schema_version, report_json, fence_token, lease_expires_at, duplicate_of,
            created_at, updated_at, expires_at, version
            """;

    private static final int IN_CLAUSE_BATCH_SIZE = 1000;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate readOnlyTx;

    public JdbcImportJobRepository(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.readOnlyTx = new TransactionTemplate(txManager);
        this.readOnlyTx.setReadOnly(true);
    }

    public sealed interface CreateJobResult permits CreateJobResult.Created, CreateJobResult.ActiveLimit {
        record Created(ImportJobRecord job) implements CreateJobResult {}
        record ActiveLimit() implements CreateJobResult {}
    }

    public sealed interface MarkUploadedResult
            permits MarkUploadedResult.Uploaded, MarkUploadedResult.DuplicateOf, MarkUploadedResult.NotUpdated {
        record Uploaded(ImportJobRecord job) implements MarkUploadedResult {}
        record DuplicateOf(UUID existingImportId) implements MarkUploadedResult {}
        record NotUpdated() implements MarkUploadedResult {}
    }

    public sealed interface TransitionResult
            permits TransitionResult.Transitioned, TransitionResult.Conflict, TransitionResult.InvalidTransition {
        record Transitioned(long newVersion) implements TransitionResult {}
        record Conflict() implements TransitionResult {}
        record InvalidTransition() implements TransitionResult {}
    }

    public sealed interface AcquireCommitResult
            permits AcquireCommitResult.Acquired, AcquireCommitResult.Conflict {
        record Acquired(long fenceToken, long newVersion) implements AcquireCommitResult {}
        record Conflict() implements AcquireCommitResult {}
    }

    public CreateJobResult createUploadingJob(UUID importId, UUID ownerUserId, ImportKind kind, OffsetDateTime expiresAt) {
        List<ImportJobRecord> inserted = jdbc.query("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, expires_at)
                VALUES (?, ?, ?, 'UPLOADING', ?)
                ON CONFLICT (owner_user_id)
                    WHERE state IN ('UPLOADING', 'UPLOADED', 'VALIDATING', 'COMMITTING')
                DO NOTHING
                RETURNING\s""" + SELECT_JOB_COLUMNS,
                JdbcImportJobRepository::mapJob,
                importId, kind.name(), ownerUserId, expiresAt);
        if (inserted.isEmpty()) {
            return new CreateJobResult.ActiveLimit();
        }
        return new CreateJobResult.Created(inserted.getFirst());
    }

    public void ensureSlots(int totalSlots) {
        if (totalSlots <= 0) {
            return;
        }
        for (int slotId = 1; slotId <= totalSlots; slotId++) {
            jdbc.update("""
                    INSERT INTO import_slots (slot_id, import_id)
                    VALUES (?, NULL)
                    ON CONFLICT (slot_id) DO NOTHING
                    """, slotId);
        }
    }

    public boolean claimSlot(UUID importId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            // Lock the import before inspecting slots. A separate statement sees the prior claim
            // after waiting for a concurrent transaction on this import at Read Committed.
            if (jdbc.queryForList("""
                    SELECT import_id FROM import_jobs WHERE import_id = ? FOR NO KEY UPDATE
                    """, UUID.class, importId).isEmpty()) {
                return false;
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM import_slots WHERE import_id = ?)
                    """, Boolean.class, importId))) {
                return true;
            }
            return jdbc.update("""
                    UPDATE import_slots
                    SET import_id = ?
                    WHERE slot_id = (
                        SELECT slot_id
                        FROM import_slots
                        WHERE import_id IS NULL
                        ORDER BY slot_id
                        FOR UPDATE SKIP LOCKED
                        LIMIT 1
                    )
                    """, importId) == 1;
        }));
    }

    public void releaseSlot(UUID importId) {
        jdbc.update("UPDATE import_slots SET import_id = NULL WHERE import_id = ?", importId);
    }

    public MarkUploadedResult markUploaded(
            UUID importId, UUID ownerUserId, ImportKind kind, String packageSha256, long packageBytes) {
        return markUploaded(importId, ownerUserId, kind, packageSha256, packageBytes, () -> {});
    }

    MarkUploadedResult markUploaded(
            UUID importId,
            UUID ownerUserId,
            ImportKind kind,
            String packageSha256,
            long packageBytes,
            Runnable beforeDedupeLookup) {
        return tx.execute(status ->
                markUploadedInTransaction(importId, ownerUserId, kind, packageSha256, packageBytes, beforeDedupeLookup));
    }

    private MarkUploadedResult markUploadedInTransaction(
            UUID importId,
            UUID ownerUserId,
            ImportKind kind,
            String packageSha256,
            long packageBytes,
            Runnable beforeDedupeLookup) {
        for (int attempt = 0; attempt < 3; attempt++) {
            List<ImportJobRecord> updated = withUniqueConflictSavepoint("import_jobs_dedupe_uidx",
                    () -> jdbc.query("""
                            UPDATE import_jobs
                            SET state = 'UPLOADED',
                                package_sha256 = ?,
                                package_bytes = ?,
                                version = version + 1,
                                updated_at = now()
                            WHERE import_id = ? AND state = 'UPLOADING' AND owner_user_id = ? AND kind = ?
                            RETURNING\s""" + SELECT_JOB_COLUMNS,
                            JdbcImportJobRepository::mapJob,
                            packageSha256, packageBytes, importId, ownerUserId, kind.name()));
            if (updated != null) {
                if (updated.isEmpty()) {
                    return new MarkUploadedResult.NotUpdated();
                }
                return new MarkUploadedResult.Uploaded(updated.getFirst());
            }
            beforeDedupeLookup.run();
            List<UUID> existing = jdbc.queryForList("""
                    SELECT import_id
                    FROM import_jobs
                    WHERE owner_user_id = ?
                      AND kind = ?
                      AND package_sha256 = ?
                      AND import_id <> ?
                      AND state IN ('UPLOADED', 'VALIDATING', 'VALIDATED', 'COMMITTING', 'COMMITTED', 'FAILED_COMMIT')
                      AND dedupe_released_at IS NULL
                    FOR UPDATE
                    """, UUID.class, ownerUserId, kind.name(), packageSha256, importId);
            if (!existing.isEmpty()) {
                UUID existingId = existing.getFirst();
                int released = jdbc.update("""
                        UPDATE import_jobs AS job
                        SET dedupe_released_at = now(), updated_at = now(), version = version + 1
                        WHERE job.import_id = ? AND job.owner_user_id = ? AND job.state = 'COMMITTED'
                          AND job.dedupe_released_at IS NULL
                          AND EXISTS (SELECT 1 FROM import_job_results WHERE import_id = job.import_id)
                          AND NOT EXISTS (
                              SELECT 1 FROM import_job_results WHERE import_id = job.import_id AND state = 'ACTIVE'
                          )
                        """, existingId, ownerUserId);
                if (released == 0) {
                    return new MarkUploadedResult.DuplicateOf(existingId);
                }
            }
        }
        return new MarkUploadedResult.NotUpdated();
    }

    public boolean markDuplicate(UUID importId, UUID duplicateOf) {
        int updated = jdbc.update("""
                UPDATE import_jobs AS candidate
                SET state = 'DUPLICATE',
                    duplicate_of = existing.import_id,
                    version = candidate.version + 1,
                    updated_at = now()
                FROM import_jobs AS existing
                WHERE candidate.import_id = ? AND candidate.state = 'UPLOADING'
                  AND existing.import_id = ? AND existing.import_id <> candidate.import_id
                  AND existing.owner_user_id = candidate.owner_user_id AND existing.kind = candidate.kind
                  AND existing.package_sha256 IS NOT NULL
                """, importId, duplicateOf);
        return updated == 1;
    }

    public TransitionResult transition(UUID importId, ImportJobState from, ImportJobState to, long expectedVersion) {
        if (from == ImportJobState.COMMITTING
                || to == ImportJobState.COMMITTING || to == ImportJobState.UPLOADED || to == ImportJobState.DUPLICATE
                || !ImportStateMachine.isValidTransition(from, to)) {
            return new TransitionResult.InvalidTransition();
        }
        List<Long> versions = jdbc.queryForList("""
                UPDATE import_jobs
                SET state = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE import_id = ? AND state = ? AND version = ?
                RETURNING version
                """, Long.class, to.name(), importId, from.name(), expectedVersion);
        if (versions.isEmpty()) {
            return new TransitionResult.Conflict();
        }
        return new TransitionResult.Transitioned(versions.get(0));
    }

    public TransitionResult completeValidation(
            UUID importId,
            ImportJobState toState,
            String schemaVersion,
            String reportJson,
            long expectedVersion) {
        if ((toState != ImportJobState.VALIDATED && toState != ImportJobState.REJECTED)
                || !ImportStateMachine.isValidTransition(ImportJobState.VALIDATING, toState)) {
            return new TransitionResult.InvalidTransition();
        }
        List<Long> versions = jdbc.queryForList("""
                UPDATE import_jobs
                SET state = ?,
                    schema_version = ?,
                    report_json = CAST(? AS jsonb),
                    version = version + 1,
                    updated_at = now()
                WHERE import_id = ? AND state = 'VALIDATING' AND version = ?
                RETURNING version
                """, Long.class, toState.name(), schemaVersion, reportJson, importId, expectedVersion);
        if (versions.isEmpty()) {
            return new TransitionResult.Conflict();
        }
        return new TransitionResult.Transitioned(versions.get(0));
    }

    public AcquireCommitResult acquireCommit(UUID importId, long expectedVersion, int leaseSeconds) {
        List<AcquireCommitResult.Acquired> acquired = withUniqueConflictSavepoint("import_jobs_active_owner_uidx",
                () -> jdbc.query("""
                        UPDATE import_jobs
                        SET state = 'COMMITTING',
                            fence_token = fence_token + 1,
                            lease_expires_at = now() + (? * interval '1 second'),
                            version = version + 1,
                            updated_at = now()
                        WHERE import_id = ?
                          AND state IN ('VALIDATED', 'FAILED_COMMIT')
                          AND expires_at > clock_timestamp()
                          AND version = ?
                        RETURNING fence_token, version
                        """,
                        (rs, rowNum) -> new AcquireCommitResult.Acquired(
                                rs.getLong("fence_token"), rs.getLong("version")),
                        leaseSeconds, importId, expectedVersion));
        if (acquired == null || acquired.isEmpty()) {
            return new AcquireCommitResult.Conflict();
        }
        return acquired.getFirst();
    }

    public boolean renewLease(UUID importId, long fenceToken, int leaseSeconds) {
        int updated = jdbc.update("""
                UPDATE import_jobs
                SET lease_expires_at = now() + (? * interval '1 second'),
                    updated_at = now()
                WHERE import_id = ?
                  AND state = 'COMMITTING'
                  AND fence_token = ?
                  AND lease_expires_at IS NOT NULL
                  AND lease_expires_at > clock_timestamp()
                """, leaseSeconds, importId, fenceToken);
        return updated == 1;
    }

    public boolean completeCommit(UUID importId, long fenceToken) {
        return finishCommit(importId, fenceToken, ImportJobState.COMMITTED);
    }

    public boolean failCommit(UUID importId, long fenceToken) {
        return finishCommit(importId, fenceToken, ImportJobState.FAILED_COMMIT);
    }

    private boolean finishCommit(UUID importId, long fenceToken, ImportJobState state) {
        int updated = jdbc.update("""
                UPDATE import_jobs
                SET state = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE import_id = ? AND state = 'COMMITTING' AND fence_token = ?
                  AND (? = 'FAILED_COMMIT' OR lease_expires_at > clock_timestamp())
                """, state.name(), importId, fenceToken, state.name());
        return updated == 1;
    }

    public boolean takeOverExpiredCommit(UUID importId) {
        Boolean result = tx.execute(status -> {
            List<Boolean> expired = jdbc.queryForList("""
                    SELECT (state = 'COMMITTING' AND lease_expires_at IS NOT NULL AND lease_expires_at < now())
                    FROM import_jobs
                    WHERE import_id = ?
                    FOR UPDATE
                    """, Boolean.class, importId);
            if (expired.isEmpty() || !Boolean.TRUE.equals(expired.get(0))) {
                return false;
            }
            int updated = jdbc.update("""
                    UPDATE import_jobs
                    SET state = 'FAILED_COMMIT',
                        fence_token = fence_token + 1,
                        version = version + 1,
                        updated_at = now()
                    WHERE import_id = ? AND state = 'COMMITTING'
                    """, importId);
            return updated == 1;
        });
        return Boolean.TRUE.equals(result);
    }

    public boolean upsertMediaLedger(
            UUID importId, String ref, String sha256, String finalName, ImportMediaState state, long fenceToken) {
        Boolean result = tx.execute(status -> {
            List<Boolean> valid = jdbc.queryForList("""
                    SELECT (state = 'COMMITTING' AND fence_token = ?)
                    FROM import_jobs
                    WHERE import_id = ?
                    FOR UPDATE
                    """, Boolean.class, fenceToken, importId);
            if (valid.isEmpty() || !Boolean.TRUE.equals(valid.get(0))) {
                return false;
            }
            int updated = jdbc.update("""
                    INSERT INTO import_media_ledger (import_id, ref, sha256, final_name, state, fence_token)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (import_id, ref) DO UPDATE SET
                        sha256 = EXCLUDED.sha256,
                        final_name = EXCLUDED.final_name,
                        state = EXCLUDED.state,
                        fence_token = EXCLUDED.fence_token
                    """,
                    importId, ref, sha256, finalName, state.name(), fenceToken);
            return updated == 1;
        });
        return Boolean.TRUE.equals(result);
    }

    public List<ImportMediaLedgerRecord> listMediaLedger(UUID importId) {
        return jdbc.query("""
                SELECT import_id, ref, sha256, final_name, state, fence_token
                FROM import_media_ledger
                WHERE import_id = ?
                ORDER BY ref
                """,
                (rs, rowNum) -> new ImportMediaLedgerRecord(
                        rs.getObject("import_id", UUID.class),
                        rs.getString("ref"),
                        rs.getString("sha256"),
                        rs.getString("final_name"),
                        ImportMediaState.valueOf(rs.getString("state")),
                        rs.getLong("fence_token")),
                importId);
    }

    public void addResult(UUID importId, int position, ImportResultKind resultKind, UUID resultId, ImportResultState state) {
        addResult(importId, position, resultKind, resultId, state, null, null);
    }

    public void addResult(UUID importId, int position, ImportResultKind resultKind, UUID resultId,
                          ImportResultState state, String title, String lastKnownStatus) {
        jdbc.update("""
                INSERT INTO import_job_results
                    (import_id, position, result_kind, result_id, state, title, last_known_status)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, importId, position, resultKind.name(), resultId, state.name(), title, lastKnownStatus);
    }

    public List<ImportJobResultRecord> listResults(UUID importId) {
        return jdbc.query("""
                SELECT import_id, position, result_kind, result_id, state, title, last_known_status
                FROM import_job_results
                WHERE import_id = ?
                ORDER BY position
                """,
                (rs, rowNum) -> new ImportJobResultRecord(
                        rs.getObject("import_id", UUID.class),
                        rs.getInt("position"),
                        ImportResultKind.valueOf(rs.getString("result_kind")),
                        rs.getObject("result_id", UUID.class),
                        ImportResultState.valueOf(rs.getString("state")),
                        rs.getString("title"),
                        rs.getString("last_known_status")),
                importId);
    }

    public boolean markResultDeleted(UUID importId, int position) {
        int updated = jdbc.update("""
                UPDATE import_job_results
                SET state = 'DELETED'
                WHERE import_id = ? AND position = ? AND state = 'ACTIVE'
                """, importId, position);
        return updated == 1;
    }

    public boolean markOutputDeleted(UUID ownerUserId, UUID quizId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            List<UUID> jobs = jdbc.queryForList("""
                    SELECT job.import_id FROM import_jobs AS job
                    JOIN import_job_results AS result ON result.import_id = job.import_id
                    WHERE job.owner_user_id = ? AND job.state = 'COMMITTED'
                      AND result.result_kind = 'QUIZ' AND result.result_id = ? AND result.state = 'ACTIVE'
                    ORDER BY job.import_id
                    FOR UPDATE OF job
                    """, UUID.class, ownerUserId, quizId);
            boolean updated = false;
            for (UUID job : jobs) {
                updated |= jdbc.update("""
                        UPDATE import_job_results SET state = 'DELETED'
                        WHERE import_id = ? AND result_kind = 'QUIZ' AND result_id = ? AND state = 'ACTIVE'
                        """, job, quizId) > 0;
            }
            return updated;
        }));
    }

    public Optional<ImportJobRecord> findById(UUID importId) {
        return jdbc.query("SELECT " + SELECT_JOB_COLUMNS + " FROM import_jobs WHERE import_id = ?",
                JdbcImportJobRepository::mapJob, importId).stream().findFirst();
    }

    public Optional<ImportJobRecord> findOwnedExam(UUID ownerUserId, UUID importId) {
        return jdbc.query("SELECT " + SELECT_JOB_COLUMNS
                        + " FROM import_jobs WHERE import_id = ? AND owner_user_id = ? AND kind = 'EXAM'",
                JdbcImportJobRepository::mapJob, importId, ownerUserId).stream().findFirst();
    }

    public record UnreferencedLedgerItem(UUID importId, String ref, String finalName) {}

    public int takeOverExpiredCommitsBatch(int limit) {
        if (limit <= 0) {
            return 0;
        }
        Integer count = tx.execute(status -> {
            List<UUID> expiredIds = jdbc.queryForList("""
                    SELECT import_id
                    FROM import_jobs
                    WHERE state = 'COMMITTING'
                      AND lease_expires_at IS NOT NULL
                      AND lease_expires_at < now()
                    ORDER BY lease_expires_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT ?
                    """, UUID.class, limit);
            int takenOver = 0;
            for (UUID importId : expiredIds) {
                int updated = jdbc.update("""
                        UPDATE import_jobs
                        SET state = 'FAILED_COMMIT',
                            fence_token = fence_token + 1,
                            version = version + 1,
                            updated_at = now()
                        WHERE import_id = ?
                          AND state = 'COMMITTING'
                          AND lease_expires_at IS NOT NULL
                          AND lease_expires_at < now()
                        """, importId);
                if (updated == 1) {
                    jdbc.update("UPDATE import_slots SET import_id = NULL WHERE import_id = ?", importId);
                    takenOver++;
                }
            }
            return takenOver;
        });
        return count == null ? 0 : count;
    }

    public List<UUID> expireJobsBatch(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<UUID> expired = tx.execute(status -> {
            List<ImportJobRecord> candidates = jdbc.query("""
                    SELECT\s""" + SELECT_JOB_COLUMNS + """
                    FROM import_jobs
                    WHERE state IN ('UPLOADING', 'UPLOADED', 'VALIDATING', 'VALIDATED', 'FAILED_COMMIT')
                      AND expires_at < now()
                    ORDER BY expires_at
                    FOR UPDATE SKIP LOCKED
                    LIMIT ?
                    """, JdbcImportJobRepository::mapJob, limit);
            List<UUID> transitioned = new ArrayList<>();
            for (ImportJobRecord job : candidates) {
                if (job.state() == ImportJobState.FAILED_COMMIT) {
                    jdbc.update("""
                            UPDATE import_media_ledger
                            SET state = 'ABANDONED'
                            WHERE import_id = ? AND state IN ('PLANNED', 'MOVED')
                            """, job.importId());
                }
                int updated = jdbc.update("""
                        UPDATE import_jobs
                        SET state = 'EXPIRED',
                            version = version + 1,
                            updated_at = now()
                        WHERE import_id = ? AND state = ? AND version = ?
                        """, job.importId(), job.state().name(), job.version());
                if (updated == 1) {
                    jdbc.update("UPDATE import_slots SET import_id = NULL WHERE import_id = ?", job.importId());
                    transitioned.add(job.importId());
                }
            }
            return List.copyOf(transitioned);
        });
        return expired == null ? List.of() : expired;
    }

    public int releaseOrphanedSlots() {
        return jdbc.update("""
                UPDATE import_slots AS s
                SET import_id = NULL
                FROM import_jobs AS j
                WHERE s.import_id = j.import_id
                  AND j.state NOT IN ('UPLOADING', 'UPLOADED', 'VALIDATING', 'COMMITTING')
                """);
    }

    public Set<UUID> findTerminalJobIds(Collection<UUID> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return Set.of();
        }
        List<UUID> idList = candidateIds instanceof List<UUID> list ? list : new ArrayList<>(candidateIds);
        Set<UUID> result = new HashSet<>();
        for (int i = 0; i < idList.size(); i += IN_CLAUSE_BATCH_SIZE) {
            List<UUID> batch = idList.subList(i, Math.min(i + IN_CLAUSE_BATCH_SIZE, idList.size()));
            String placeholders = String.join(", ", Collections.nCopies(batch.size(), "?"));
            String sql = "SELECT import_id FROM import_jobs WHERE import_id IN (" + placeholders + ") "
                    + "AND state IN ('DUPLICATE', 'FAILED', 'REJECTED', 'EXPIRED', 'CANCELLED', 'COMMITTED')";
            result.addAll(jdbc.queryForList(sql, UUID.class, batch.toArray()));
        }
        return result;
    }

    public Map<UUID, ImportJobState> findJobStatesByIds(Collection<UUID> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> idList = candidateIds instanceof List<UUID> list ? list : new ArrayList<>(candidateIds);
        return readOnlyTx.execute(status -> {
            Map<UUID, ImportJobState> states = new HashMap<>();
            for (int i = 0; i < idList.size(); i += IN_CLAUSE_BATCH_SIZE) {
                List<UUID> batch = idList.subList(i, Math.min(i + IN_CLAUSE_BATCH_SIZE, idList.size()));
                String placeholders = String.join(", ", Collections.nCopies(batch.size(), "?"));
                String sql = "SELECT import_id, state FROM import_jobs WHERE import_id IN (" + placeholders + ")";
                jdbc.query(sql, rs -> {
                    states.put(rs.getObject("import_id", UUID.class), ImportJobState.valueOf(rs.getString("state")));
                }, batch.toArray());
            }
            return Map.copyOf(states);
        });
    }

    public List<UUID> findExpiredCommittingJobIds() {
        return readOnlyTx.execute(status -> jdbc.queryForList("""
                SELECT import_id
                FROM import_jobs
                WHERE state = 'COMMITTING'
                  AND lease_expires_at IS NOT NULL
                  AND lease_expires_at < now()
                ORDER BY lease_expires_at
                """, UUID.class));
    }

    public List<UUID> findCommittedJobsMissingOutputsOrProvenance() {
        return readOnlyTx.execute(status -> jdbc.queryForList("""
                SELECT j.import_id
                FROM import_jobs j
                WHERE j.state = 'COMMITTED'
                  AND (
                    NOT EXISTS (SELECT 1 FROM import_job_results r WHERE r.import_id = j.import_id)
                    OR EXISTS (
                      SELECT 1 FROM import_job_results r
                      WHERE r.import_id = j.import_id
                        AND r.state = 'ACTIVE'
                        AND r.result_kind = 'QUIZ'
                        AND (
                          NOT EXISTS (SELECT 1 FROM toeic_quizzes q WHERE q.quiz_id = r.result_id)
                          OR NOT EXISTS (
                            SELECT 1 FROM content_provenance p
                            WHERE p.resource_type = 'QUIZ' AND p.resource_id = r.result_id
                          )
                        )
                    )
                  )
                ORDER BY j.created_at
                """, UUID.class));
    }

    public List<UnreferencedLedgerItem> findUnreferencedMovedLedger() {
        return readOnlyTx.execute(status -> jdbc.query("""
                SELECT l.import_id, l.ref, l.final_name
                FROM import_media_ledger l
                JOIN import_jobs j ON j.import_id = l.import_id
                WHERE l.state = 'MOVED'
                  AND j.state NOT IN ('COMMITTING', 'FAILED_COMMIT')
                ORDER BY l.import_id, l.ref
                """,
                (rs, rowNum) -> new UnreferencedLedgerItem(
                        rs.getObject("import_id", UUID.class),
                        rs.getString("ref"),
                        rs.getString("final_name"))));
    }

    // UPDATE has no ON CONFLICT clause. Recover only the expected index violation,
    // using the transaction-bound JDBC connection even when the caller owns the transaction.
    // A null result represents that conflict; an empty RETURNING result represents a CAS miss.
    private <T> T withUniqueConflictSavepoint(String index, Supplier<T> update) {
        return tx.execute(status -> jdbc.execute((ConnectionCallback<T>) connection -> {
            Savepoint savepoint = connection.setSavepoint();
            T result;
            try {
                result = update.get();
            } catch (DuplicateKeyException ex) {
                if (!isUniqueIndexViolation(ex, index)) {
                    throw ex;
                }
                connection.rollback(savepoint);
                result = null;
            }
            connection.releaseSavepoint(savepoint);
            return result;
        }));
    }

    private static boolean isUniqueIndexViolation(DuplicateKeyException ex, String index) {
        return ex.getMostSpecificCause() instanceof SQLException sql
                && "23505".equals(sql.getSQLState())
                && sql.getMessage().contains("\"" + index + "\"");
    }

    private static ImportJobRecord mapJob(ResultSet rs, int rowNum) throws SQLException {
        return new ImportJobRecord(
                rs.getObject("import_id", UUID.class),
                ImportKind.valueOf(rs.getString("kind")),
                rs.getObject("owner_user_id", UUID.class),
                ImportJobState.valueOf(rs.getString("state")),
                rs.getString("package_sha256"),
                rs.getObject("package_bytes", Long.class),
                rs.getString("schema_version"),
                rs.getString("report_json"),
                rs.getLong("fence_token"),
                rs.getObject("lease_expires_at", OffsetDateTime.class),
                rs.getObject("duplicate_of", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getObject("expires_at", OffsetDateTime.class),
                rs.getLong("version")
        );
    }
}
