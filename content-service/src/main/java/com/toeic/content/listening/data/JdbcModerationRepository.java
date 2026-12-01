package com.toeic.content.listening.data;

import com.toeic.content.listening.core.ModerationRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public class JdbcModerationRepository implements ModerationRepository {
    private static final String COLUMNS = "log_id, actor_user_id, lesson_id, target_user_id, action, reason_code, note, created_at";
    private final JdbcTemplate jdbc;

    public JdbcModerationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Entry entry) {
        jdbc.update("""
                INSERT INTO listening_moderation_log (log_id, actor_user_id, lesson_id, target_user_id, action, reason_code, note, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                entry.logId(),
                entry.actorUserId(),
                entry.lessonId(),
                entry.targetUserId(),
                entry.action().name(),
                entry.reasonCode() == null ? null : entry.reasonCode().name(),
                entry.note(),
                Timestamp.from(entry.createdAt()));
    }

    @Override
    public List<Entry> findByLessonId(UUID lessonId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM listening_moderation_log WHERE lesson_id = ? ORDER BY created_at DESC",
                this::mapRow, lessonId);
    }

    @Override
    public List<Entry> findByTargetUserId(UUID targetUserId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM listening_moderation_log WHERE target_user_id = ? ORDER BY created_at DESC",
                this::mapRow, targetUserId);
    }

    private Entry mapRow(ResultSet rs, int rowNum) throws SQLException {
        String reason = rs.getString("reason_code");
        return new Entry(
                rs.getObject("log_id", UUID.class),
                rs.getObject("actor_user_id", UUID.class),
                rs.getObject("lesson_id", UUID.class),
                rs.getObject("target_user_id", UUID.class),
                Action.valueOf(rs.getString("action")),
                reason == null ? null : ReasonCode.valueOf(reason),
                rs.getString("note"),
                rs.getTimestamp("created_at").toInstant());
    }
}
