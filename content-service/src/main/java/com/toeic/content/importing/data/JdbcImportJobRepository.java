package com.toeic.content.importing.data;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.core.ImportMediaState;
import com.toeic.content.importing.core.ImportResultKind;
import com.toeic.content.importing.core.ImportResultState;
import com.toeic.content.importing.core.ImportStateMachine;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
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

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public JdbcImportJobRepository(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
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
        try {
            ImportJobRecord inserted = jdbc.queryForObject("""
                    INSERT INTO import_jobs (import_id, kind, owner_user_id, state, expires_at)
                    VALUES (?, ?, ?, 'UPLOADING', ?)
                    RETURNING\s""" + SELECT_JOB_COLUMNS,
                    JdbcImportJobRepository::mapJob,
                    importId, kind.name(), ownerUserId, expiresAt);
            return new CreateJobResult.Created(inserted);
        } catch (DuplicateKeyException ex) {
            return new CreateJobResult.ActiveLimit();
        }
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
        int updated = jdbc.update("""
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
                """, importId);
        return updated == 1;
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
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                List<ImportJobRecord> updated = jdbc.query("""
                        UPDATE import_jobs
                        SET state = 'UPLOADED',
                            package_sha256 = ?,
                            package_bytes = ?,
                            version = version + 1,
                            updated_at = now()
                        WHERE import_id = ? AND state = 'UPLOADING'
                        RETURNING\s""" + SELECT_JOB_COLUMNS,
                        JdbcImportJobRepository::mapJob,
                        packageSha256, packageBytes, importId);
                if (updated.isEmpty()) {
                    return new MarkUploadedResult.NotUpdated();
                }
                return new MarkUploadedResult.Uploaded(updated.get(0));
            } catch (DuplicateKeyException ex) {
                if (!isConstraintViolation(ex, "import_jobs_dedupe_uidx")) {
                    throw ex;
                }
                beforeDedupeLookup.run();
                List<UUID> existing = jdbc.queryForList("""
                        SELECT import_id
                        FROM import_jobs
                        WHERE owner_user_id = ?
                          AND kind = ?
                          AND package_sha256 = ?
                          AND state IN ('UPLOADED', 'VALIDATING', 'VALIDATED', 'COMMITTING', 'COMMITTED', 'FAILED_COMMIT')
                        LIMIT 1
                        """, UUID.class, ownerUserId, kind.name(), packageSha256);
                if (!existing.isEmpty()) {
                    return new MarkUploadedResult.DuplicateOf(existing.get(0));
                }
            }
        }
        return new MarkUploadedResult.NotUpdated();
    }

    public boolean markDuplicate(UUID importId, UUID duplicateOf) {
        int updated = jdbc.update("""
                UPDATE import_jobs
                SET state = 'DUPLICATE',
                    duplicate_of = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE import_id = ? AND state = 'UPLOADING'
                """, duplicateOf, importId);
        return updated == 1;
    }

    public TransitionResult transition(UUID importId, ImportJobState from, ImportJobState to, long expectedVersion) {
        if (to == ImportJobState.COMMITTING || !ImportStateMachine.isValidTransition(from, to)) {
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

    public AcquireCommitResult acquireCommit(UUID importId, long expectedVersion, int leaseSeconds) {
        try {
            List<AcquireCommitResult.Acquired> acquired = jdbc.query("""
                    UPDATE import_jobs
                    SET state = 'COMMITTING',
                        fence_token = fence_token + 1,
                        lease_expires_at = now() + (? * interval '1 second'),
                        version = version + 1,
                        updated_at = now()
                    WHERE import_id = ?
                      AND state IN ('VALIDATED', 'FAILED_COMMIT')
                      AND version = ?
                    RETURNING fence_token, version
                    """,
                    (rs, rowNum) -> new AcquireCommitResult.Acquired(
                            rs.getLong("fence_token"), rs.getLong("version")),
                    leaseSeconds, importId, expectedVersion);
            if (acquired.isEmpty()) {
                return new AcquireCommitResult.Conflict();
            }
            return acquired.get(0);
        } catch (DuplicateKeyException ex) {
            if (!isConstraintViolation(ex, "import_jobs_active_owner_uidx")) {
                throw ex;
            }
            return new AcquireCommitResult.Conflict();
        }
    }

    public boolean renewLease(UUID importId, long fenceToken, int leaseSeconds) {
        int updated = jdbc.update("""
                UPDATE import_jobs
                SET lease_expires_at = now() + (? * interval '1 second'),
                    updated_at = now()
                WHERE import_id = ? AND state = 'COMMITTING' AND fence_token = ?
                """, leaseSeconds, importId, fenceToken);
        return updated == 1;
    }

    public boolean completeCommit(UUID importId, long fenceToken) {
        int updated = jdbc.update("""
                UPDATE import_jobs
                SET state = 'COMMITTED',
                    version = version + 1,
                    updated_at = now()
                WHERE import_id = ? AND state = 'COMMITTING' AND fence_token = ?
                """, importId, fenceToken);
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
        jdbc.update("""
                INSERT INTO import_job_results (import_id, position, result_kind, result_id, state)
                VALUES (?, ?, ?, ?, ?)
                """, importId, position, resultKind.name(), resultId, state.name());
    }

    public List<ImportJobResultRecord> listResults(UUID importId) {
        return jdbc.query("""
                SELECT import_id, position, result_kind, result_id, state
                FROM import_job_results
                WHERE import_id = ?
                ORDER BY position
                """,
                (rs, rowNum) -> new ImportJobResultRecord(
                        rs.getObject("import_id", UUID.class),
                        rs.getInt("position"),
                        ImportResultKind.valueOf(rs.getString("result_kind")),
                        rs.getObject("result_id", UUID.class),
                        ImportResultState.valueOf(rs.getString("state"))),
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

    public Optional<ImportJobRecord> findById(UUID importId) {
        return jdbc.query("SELECT " + SELECT_JOB_COLUMNS + " FROM import_jobs WHERE import_id = ?",
                JdbcImportJobRepository::mapJob, importId).stream().findFirst();
    }

    private static boolean isConstraintViolation(DuplicateKeyException ex, String constraintName) {
        Throwable cur = ex;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains(constraintName)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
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
