package com.toeic.interaction.listening.data;

import com.toeic.interaction.listening.core.ListeningProgress;
import com.toeic.interaction.listening.core.ListeningProgressRepository;
import com.toeic.interaction.listening.core.PageResult;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcListeningProgressRepository implements ListeningProgressRepository {
    private static final String COLUMNS =
            "lesson_id, last_position_ms, max_position_ms, completed, playback_rate, updated_at";

    private final JdbcTemplate jdbc;

    public JdbcListeningProgressRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public ListeningProgress upsert(
            UUID userId,
            UUID lessonId,
            int lastPositionMs,
            int maxPositionMs,
            boolean completed,
            BigDecimal playbackRate,
            Instant now) {
        return jdbc.queryForObject("""
                INSERT INTO listening_progress (
                    user_id, lesson_id, last_position_ms, max_position_ms, completed, playback_rate, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, lesson_id) DO UPDATE SET
                    last_position_ms = EXCLUDED.last_position_ms,
                    max_position_ms = GREATEST(listening_progress.max_position_ms, EXCLUDED.max_position_ms),
                    completed = listening_progress.completed OR EXCLUDED.completed,
                    playback_rate = EXCLUDED.playback_rate,
                    updated_at = EXCLUDED.updated_at
                RETURNING\s""" + COLUMNS,
                JdbcListeningProgressRepository::mapRow,
                userId,
                lessonId,
                lastPositionMs,
                Math.max(lastPositionMs, maxPositionMs),
                completed,
                playbackRate,
                timestamp(now));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ListeningProgress> find(UUID userId, UUID lessonId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                JdbcListeningProgressRepository::mapRow,
                userId,
                lessonId).stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ListeningProgress> findByUser(UUID userId, int page, int size) {
        Long totalCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_progress WHERE user_id = ?",
                Long.class,
                userId);
        long total = totalCount == null ? 0L : totalCount;
        long offset = (long) page * size;
        List<ListeningProgress> items = jdbc.query(
                "SELECT " + COLUMNS + " FROM listening_progress WHERE user_id = ? "
                        + "ORDER BY updated_at DESC, lesson_id ASC LIMIT ? OFFSET ?",
                JdbcListeningProgressRepository::mapRow,
                userId,
                size,
                offset);
        return new PageResult<>(items, total, page, size);
    }

    private static ListeningProgress mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ListeningProgress(
                rs.getObject("lesson_id", UUID.class),
                rs.getInt("last_position_ms"),
                rs.getInt("max_position_ms"),
                rs.getBoolean("completed"),
                rs.getBigDecimal("playback_rate"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
