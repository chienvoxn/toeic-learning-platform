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
            if (record.status() == QuizMediaStatus.READY && !targets.isEmpty()) {
                for (QuestionLinkTarget target : targets) {
                    insertedLinks += jdbc.update("""
                            INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role, removed_at)
                            VALUES (?, ?, ?, ?, ?, NULL)
                            ON CONFLICT (quiz_id, question_id, role) WHERE removed_at IS NULL DO NOTHING
                            """,
                            UUID.randomUUID(),
                            record.mediaId(),
                            target.quizId(),
                            target.questionId(),
                            target.role().name());
                }
            }
            return new LegacyMediaUpsertOutcome(record, insertedLinks);
        }));
    }

    @Override
    public <T> Optional<T> runWithReplicaLock(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        DataSource dataSource = jdbc.getDataSource();
        if (dataSource == null) {
            throw new IllegalStateException("JdbcTemplate has no DataSource configured");
        }
        try (Connection lockConnection = dataSource.getConnection()) {
            boolean acquired = tryAdvisoryLock(lockConnection);
            if (!acquired) {
                return Optional.empty();
            }
            try {
                return Optional.ofNullable(action.get());
            } finally {
                releaseAdvisoryLock(lockConnection);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to coordinate legacy media verifier advisory lock", ex);
        }
    }

    private static boolean tryAdvisoryLock(Connection conn) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT pg_try_advisory_lock(?, hashtext(COALESCE(current_schema(), 'public')))")) {
            stmt.setInt(1, ADVISORY_LOCK_NAMESPACE);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private static void releaseAdvisoryLock(Connection conn) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT pg_advisory_unlock(?, hashtext(COALESCE(current_schema(), 'public')))")) {
            stmt.setInt(1, ADVISORY_LOCK_NAMESPACE);
            try (ResultSet ignored = stmt.executeQuery()) {
                // released
            }
        } catch (SQLException ex) {
            log.warn("Could not explicitly release legacy media verifier advisory lock; connection close will release it: {}",
                    ex.getMessage());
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
