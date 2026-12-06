package com.toeic.content.media.data;

import com.toeic.content.media.core.QuestionMediaReference;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaLinkRecord;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaRegistryPort;
import com.toeic.content.media.core.QuizMediaStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public class JdbcQuizMediaRepository implements QuizMediaRegistryPort {
    private static final Logger log = LoggerFactory.getLogger(JdbcQuizMediaRepository.class);

    /** Stable PostgreSQL advisory lock namespace for legacy quiz media verification. */
    public static final int ADVISORY_LOCK_NAMESPACE = 492_817_263;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactionTemplate;

    public JdbcQuizMediaRepository(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager"));
    }

    @Override
    public List<QuestionMediaReference> findAllQuestionMediaReferences() {
        List<QuestionMediaReference> refs = new ArrayList<>();
        jdbc.query("""
                SELECT quiz_id, question_id, audio_url, image_url
                FROM toeic_questions
                WHERE (audio_url IS NOT NULL AND btrim(audio_url) <> '')
                   OR (image_url IS NOT NULL AND btrim(image_url) <> '')
                ORDER BY quiz_id, question_id
                """, rs -> {
            UUID quizId = rs.getObject("quiz_id", UUID.class);
            UUID questionId = rs.getObject("question_id", UUID.class);
            String audioUrl = rs.getString("audio_url");
            String imageUrl = rs.getString("image_url");
            if (audioUrl != null && !audioUrl.isBlank()) {
                refs.add(new QuestionMediaReference(quizId, questionId, QuizMediaKind.AUDIO, audioUrl));
            }
            if (imageUrl != null && !imageUrl.isBlank()) {
                refs.add(new QuestionMediaReference(quizId, questionId, QuizMediaKind.IMAGE, imageUrl));
            }
        });
        return refs;
    }

    @Override
    public Map<String, QuizMediaRecord> findAllQuizMediaByFileName() {
        Map<String, QuizMediaRecord> result = new HashMap<>();
        jdbc.query("""
                SELECT media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime,
                       sha256, size_bytes, status, legacy, created_at, verified_at
                FROM quiz_media
                """, rs -> {
            QuizMediaRecord record = mapMediaRecord(rs);
            result.put(record.fileName(), record);
        });
        return result;
    }

    @Override
    public Optional<QuizMediaRecord> findByFileName(String fileName) {
        return jdbc.query("""
                SELECT media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime,
                       sha256, size_bytes, status, legacy, created_at, verified_at
                FROM quiz_media
                WHERE file_name = ?
                """, (rs, rowNum) -> mapMediaRecord(rs), fileName).stream().findFirst();
    }

    public Optional<QuizMediaRecord> findPublicMedia(String fileName) {
        return jdbc.query("""
                SELECT m.* FROM quiz_media m
                WHERE m.file_name = ? AND m.status = 'READY'
                  AND EXISTS (
                      SELECT 1 FROM quiz_media_links l
                      WHERE l.media_id = m.media_id AND l.removed_at IS NULL
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM quiz_media_links l
                      LEFT JOIN toeic_questions q ON q.question_id = l.question_id AND q.quiz_id = l.quiz_id
                      LEFT JOIN toeic_quizzes z ON z.quiz_id = q.quiz_id
                      WHERE l.media_id = m.media_id AND l.removed_at IS NULL
                        AND NOT ((z.published AND NOT z.premium) IS TRUE)
                  )
                """, (rs, row) -> mapMediaRecord(rs), fileName).stream().findFirst();
    }

    public Optional<ContextMedia> findContextMedia(UUID quizId, UUID questionId, QuizMediaKind role) {
        return jdbc.query("""
                SELECT m.*, z.owner_user_id, z.published, z.premium
                FROM quiz_media_links l
                JOIN toeic_questions q ON q.question_id = l.question_id AND q.quiz_id = l.quiz_id
                JOIN toeic_quizzes z ON z.quiz_id = q.quiz_id
                JOIN quiz_media m ON m.media_id = l.media_id
                WHERE l.quiz_id = ? AND l.question_id = ? AND l.role = ?
                  AND l.removed_at IS NULL AND m.status = 'READY' AND m.kind = l.role
                """, (rs, row) -> new ContextMedia(mapMediaRecord(rs),
                rs.getObject("owner_user_id", UUID.class), rs.getBoolean("published"),
                rs.getBoolean("premium")), quizId, questionId, role.name()).stream().findFirst();
    }

    public Optional<QuizMediaRecord> findUnlinkedUpload(UUID mediaId, UUID uploader) {
        return jdbc.query("""
                SELECT * FROM quiz_media
                WHERE media_id = ? AND uploader_user_id = ? AND status = 'UNLINKED'
                """, (rs, row) -> mapMediaRecord(rs), mediaId, uploader).stream().findFirst();
    }

    public record ContextMedia(QuizMediaRecord media, UUID ownerId, boolean published, boolean premium) {}

    public void lockAgainstLegacyVerifier() {
        jdbc.query("""
                SELECT pg_advisory_xact_lock_shared(?, hashtext(COALESCE(current_schema(), 'public')))
                """, rs -> {}, ADVISORY_LOCK_NAMESPACE);
    }

    public void insertUpload(QuizMediaRecord upload) {
        jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, uploader_user_id, kind, declared_mime,
                                        verified_mime, sha256, size_bytes, status, legacy, verified_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'UNLINKED', false, ?)
                """, upload.mediaId(), upload.fileName(), upload.uploaderUserId(), upload.kind().name(),
                upload.declaredMime(), upload.verifiedMime(), upload.sha256(), upload.sizeBytes(),
                upload.verifiedAt());
    }

    public Optional<QuizMediaRecord> lockByFileName(String fileName) {
        return jdbc.query("""
                SELECT media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime,
                       sha256, size_bytes, status, legacy, created_at, verified_at
                FROM quiz_media WHERE file_name = ? FOR UPDATE
                """, (rs, rowNum) -> mapMediaRecord(rs), fileName).stream().findFirst();
    }

    public void retireQuizLinks(UUID quizId) {
        jdbc.update("""
                UPDATE quiz_media_links SET removed_at = now()
                WHERE quiz_id = ? AND removed_at IS NULL
                """, quizId);
    }

    public void linkQuestion(UUID mediaId, UUID quizId, UUID questionId, QuizMediaKind role) {
        jdbc.update("""
                INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), mediaId, quizId, questionId, role.name());
        jdbc.update("UPDATE quiz_media SET status = 'READY' WHERE media_id = ? AND status = 'UNLINKED'",
                mediaId);
    }

    @Override
    public Set<ActiveLinkKey> findAllActiveLinkKeys() {
        Set<ActiveLinkKey> keys = new HashSet<>();
        jdbc.query("""
                SELECT media_id, quiz_id, question_id, role
                FROM quiz_media_links
                WHERE removed_at IS NULL
                """, rs -> {
            keys.add(new ActiveLinkKey(
                    rs.getObject("media_id", UUID.class),
                    rs.getObject("quiz_id", UUID.class),
                    rs.getObject("question_id", UUID.class),
                    QuizMediaKind.valueOf(rs.getString("role"))
            ));
        });
        return keys;
    }

    @Override
    public List<QuizMediaLinkRecord> findActiveLinksByMediaId(UUID mediaId) {
        return jdbc.query("""
                SELECT link_id, media_id, quiz_id, question_id, role, removed_at
                FROM quiz_media_links
                WHERE media_id = ? AND removed_at IS NULL
                ORDER BY quiz_id, question_id, role
                """, (rs, rowNum) -> new QuizMediaLinkRecord(
                rs.getObject("link_id", UUID.class),
                rs.getObject("media_id", UUID.class),
                rs.getObject("quiz_id", UUID.class),
                rs.getObject("question_id", UUID.class),
                QuizMediaKind.valueOf(rs.getString("role")),
                rs.getObject("removed_at", OffsetDateTime.class)
        ), mediaId);
    }

    @Override
    public Optional<LegacyMediaUpsertOutcome> upsertLegacyMediaAndLinks(
            LegacyMediaUpsert upsert,
            List<QuestionLinkTarget> linksToEnsure) {
        Objects.requireNonNull(upsert, "upsert");
        List<QuestionLinkTarget> targets = linksToEnsure == null ? List.of() : linksToEnsure;

        return Optional.ofNullable(transactionTemplate.execute(status -> {
            List<QuizMediaRecord> upserted = jdbc.query("""
                    INSERT INTO quiz_media (
                        media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime,
                        sha256, size_bytes, status, legacy, created_at, verified_at
                    ) VALUES (?, ?, NULL, ?, ?, ?, ?, ?, ?, TRUE, now(), ?)
                    ON CONFLICT (file_name) DO UPDATE SET
                        kind = EXCLUDED.kind,
                        declared_mime = EXCLUDED.declared_mime,
                        verified_mime = EXCLUDED.verified_mime,
                        sha256 = EXCLUDED.sha256,
                        size_bytes = EXCLUDED.size_bytes,
                        status = EXCLUDED.status,
                        verified_at = EXCLUDED.verified_at
                    WHERE quiz_media.legacy = TRUE
                    RETURNING media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime,
                              sha256, size_bytes, status, legacy, created_at, verified_at
                    """,
                    (rs, rowNum) -> mapMediaRecord(rs),
                    UUID.randomUUID(),
                    upsert.fileName(),
                    upsert.kind() != null ? upsert.kind().name() : null,
                    upsert.declaredMime(),
                    upsert.verifiedMime(),
                    upsert.sha256(),
                    upsert.sizeBytes(),
                    upsert.status().name(),
                    upsert.verifiedAt());

            if (upserted.isEmpty()) {
                // Row already exists with legacy = FALSE (managed upload); never touch it.
                return null;
            }
            QuizMediaRecord record = upserted.get(0);
            int insertedLinks = 0;
            if (record.status() == QuizMediaStatus.READY) {
                insertedLinks = syncLinksInCurrentTransaction(record.mediaId(), targets).linksCreated();
            }
            return new LegacyMediaUpsertOutcome(record, insertedLinks);
        }));
    }

    @Override
    public LinkSyncOutcome syncActiveLinksForLegacyReady(
            UUID mediaId,
            List<QuestionLinkTarget> currentTargets) {
        Objects.requireNonNull(mediaId, "mediaId");
        List<QuestionLinkTarget> targets = currentTargets == null ? List.of() : currentTargets;

        LinkSyncOutcome outcome = transactionTemplate.execute(status -> {
            List<UUID> verifiedLegacyReady = jdbc.query("""
                    SELECT media_id
                    FROM quiz_media
                    WHERE media_id = ? AND legacy = TRUE AND status = 'READY'
                    FOR SHARE
                    """, (rs, rowNum) -> rs.getObject("media_id", UUID.class), mediaId);
            if (verifiedLegacyReady.isEmpty()) {
                return new LinkSyncOutcome(0, 0);
            }
            return syncLinksInCurrentTransaction(mediaId, targets);
        });
        return outcome != null ? outcome : new LinkSyncOutcome(0, 0);
    }

    private LinkSyncOutcome syncLinksInCurrentTransaction(UUID mediaId, List<QuestionLinkTarget> targets) {
        int retired = 0;
        int inserted = 0;

        // 1. Retire active links on target slots that currently point to a DIFFERENT media row
        for (QuestionLinkTarget target : targets) {
            retired += jdbc.update("""
                    UPDATE quiz_media_links
                    SET removed_at = now()
                    WHERE quiz_id = ? AND question_id = ? AND role = ?
                      AND removed_at IS NULL
                      AND media_id <> ?
                    """,
                    target.quizId(),
                    target.questionId(),
                    target.role().name(),
                    mediaId);
        }

        // 2. Insert missing active links for this media row
        for (QuestionLinkTarget target : targets) {
            inserted += jdbc.update("""
                    INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role, removed_at)
                    VALUES (?, ?, ?, ?, ?, NULL)
                    ON CONFLICT (quiz_id, question_id, role) WHERE removed_at IS NULL DO NOTHING
                    """,
                    UUID.randomUUID(),
                    mediaId,
                    target.quizId(),
                    target.questionId(),
                    target.role().name());
        }

        // 3. Retire active links of THIS media row whose (quiz_id, question_id, role) no longer references it
        Set<QuestionLinkTarget> targetSet = new HashSet<>(targets);
        List<QuizMediaLinkRecord> currentActive = findActiveLinksByMediaId(mediaId);
        for (QuizMediaLinkRecord active : currentActive) {
            QuestionLinkTarget slot = new QuestionLinkTarget(active.quizId(), active.questionId(), active.role());
            if (!targetSet.contains(slot)) {
                retired += jdbc.update("""
                        UPDATE quiz_media_links
                        SET removed_at = now()
                        WHERE link_id = ? AND removed_at IS NULL
                        """, active.linkId());
            }
        }

        return new LinkSyncOutcome(inserted, retired);
    }

    @Override
    public <T> Optional<T> runWithReplicaLock(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        DataSource dataSource = jdbc.getDataSource();
        if (dataSource == null) {
            throw new IllegalStateException("JdbcTemplate has no DataSource configured");
        }
        Connection lockConnection = null;
        boolean originalAutoCommit = true;
        boolean autoCommitChanged = false;
        boolean aborted = false;
        try {
            lockConnection = dataSource.getConnection();
            originalAutoCommit = lockConnection.getAutoCommit();
            if (originalAutoCommit) {
                lockConnection.setAutoCommit(false);
                autoCommitChanged = true;
            }
            boolean acquired = tryAdvisoryXactLock(lockConnection);
            if (!acquired) {
                return Optional.empty();
            }
            return Optional.ofNullable(action.get());
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to coordinate legacy media verifier advisory lock", ex);
        } finally {
            if (lockConnection != null) {
                try {
                    // Rollback releases pg_try_advisory_xact_lock immediately before returning connection to pool
                    lockConnection.rollback();
                    if (autoCommitChanged) {
                        lockConnection.setAutoCommit(originalAutoCommit);
                    }
                } catch (SQLException ex) {
                    log.warn("Could not cleanly rollback/reset advisory lock connection; aborting connection to guarantee lock release: {}",
                            ex.getMessage());
                    aborted = true;
                    try {
                        lockConnection.abort(Runnable::run);
                    } catch (SQLException | RuntimeException abortEx) {
                        log.warn("Abort of advisory lock connection also failed: {}", abortEx.getMessage());
                    }
                }
                if (!aborted) {
                    try {
                        lockConnection.close();
                    } catch (SQLException closeEx) {
                        log.warn("Could not close advisory lock connection: {}", closeEx.getMessage());
                    }
                }
            }
        }
    }

    private static boolean tryAdvisoryXactLock(Connection conn) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT pg_try_advisory_xact_lock(?, hashtext(COALESCE(current_schema(), 'public')))")) {
            stmt.setInt(1, ADVISORY_LOCK_NAMESPACE);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private static QuizMediaRecord mapMediaRecord(ResultSet rs) throws SQLException {
        String kindStr = rs.getString("kind");
        Long sizeBytes = rs.getObject("size_bytes", Long.class);
        return new QuizMediaRecord(
                rs.getObject("media_id", UUID.class),
                rs.getString("file_name"),
                rs.getObject("uploader_user_id", UUID.class),
                kindStr != null ? QuizMediaKind.valueOf(kindStr) : null,
                rs.getString("declared_mime"),
                rs.getString("verified_mime"),
                rs.getString("sha256"),
                sizeBytes,
                QuizMediaStatus.valueOf(rs.getString("status")),
                rs.getBoolean("legacy"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("verified_at", OffsetDateTime.class)
        );
    }
}
