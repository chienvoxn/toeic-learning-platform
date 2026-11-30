package com.toeic.interaction.listening.data;

import com.toeic.interaction.listening.core.ListeningException;
import com.toeic.interaction.listening.core.ListeningNote;
import com.toeic.interaction.listening.core.ListeningNoteRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcListeningNoteRepository implements ListeningNoteRepository {
    private static final long NOTE_LOCK_DOMAIN = 0x4C4953544E4F5445L;
    private static final String COLUMNS =
            "note_id, lesson_id, position_ms, body, version, created_at, updated_at";

    private final JdbcTemplate jdbc;

    public JdbcListeningNoteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ListeningNote> findByLesson(UUID userId, UUID lessonId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM listening_notes WHERE user_id = ? AND lesson_id = ? "
                        + "ORDER BY created_at ASC, note_id ASC",
                JdbcListeningNoteRepository::mapRow,
                userId,
                lessonId);
    }

    @Override
    @Transactional
    public ListeningNote create(
            UUID userId,
            UUID lessonId,
            Integer positionMs,
            String body,
            Instant now,
            int maxPerLesson,
            int maxPerUser) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, lockKey(userId));

        Integer lessonCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_notes WHERE user_id = ? AND lesson_id = ?",
                Integer.class,
                userId,
                lessonId);
        if (lessonCount != null && lessonCount >= maxPerLesson) {
            throw ListeningException.limitReached("LESSON_NOTES", maxPerLesson);
        }

        Integer userCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_notes WHERE user_id = ?",
                Integer.class,
                userId);
        if (userCount != null && userCount >= maxPerUser) {
            throw ListeningException.limitReached("USER_NOTES", maxPerUser);
        }

        UUID noteId = UUID.randomUUID();
        OffsetDateTime ts = timestamp(now);
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO listening_notes (
                        note_id, user_id, lesson_id, position_ms, body, version, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, 0, ?, ?)
                    """);
            ps.setObject(1, noteId);
            ps.setObject(2, userId);
            ps.setObject(3, lessonId);
            ps.setObject(4, positionMs, Types.INTEGER);
            ps.setString(5, body);
            ps.setObject(6, ts);
            ps.setObject(7, ts);
            return ps;
        });

        return new ListeningNote(noteId, lessonId, positionMs, body, 0L, now, now);
    }

    @Override
    @Transactional
    public ListeningNote update(
            UUID userId,
            UUID noteId,
            long expectedVersion,
            Integer positionMs,
            String body,
            Instant now) {
        ListeningNote existing = jdbc.query(
                "SELECT " + COLUMNS + " FROM listening_notes WHERE note_id = ? AND user_id = ? FOR UPDATE",
                JdbcListeningNoteRepository::mapRow,
                noteId,
                userId).stream().findFirst().orElseThrow(
                () -> ListeningException.notFound("Listening note not found"));

        if (existing.version() != expectedVersion) {
            throw ListeningException.staleVersion(existing.version());
        }

        OffsetDateTime ts = timestamp(now);
        return jdbc.query(con -> {
            var ps = con.prepareStatement(
                    "UPDATE listening_notes SET position_ms = ?, body = ?, version = version + 1, updated_at = ? "
                            + "WHERE note_id = ? AND user_id = ? RETURNING " + COLUMNS);
            ps.setObject(1, positionMs, Types.INTEGER);
            ps.setString(2, body);
            ps.setObject(3, ts);
            ps.setObject(4, noteId);
            ps.setObject(5, userId);
            return ps;
        }, JdbcListeningNoteRepository::mapRow).stream().findFirst().orElseThrow(
                () -> ListeningException.notFound("Listening note not found"));
    }

    @Override
    @Transactional
    public boolean delete(UUID userId, UUID noteId) {
        int rows = jdbc.update("DELETE FROM listening_notes WHERE note_id = ? AND user_id = ?", noteId, userId);
        return rows > 0;
    }

    private static ListeningNote mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ListeningNote(
                rs.getObject("note_id", UUID.class),
                rs.getObject("lesson_id", UUID.class),
                rs.getObject("position_ms", Integer.class),
                rs.getString("body"),
                rs.getLong("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static long lockKey(UUID userId) {
        return NOTE_LOCK_DOMAIN ^ userId.getMostSignificantBits() ^ userId.getLeastSignificantBits();
    }
}
