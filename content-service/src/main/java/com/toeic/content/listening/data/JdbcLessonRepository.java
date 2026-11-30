package com.toeic.content.listening.data;

import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.LessonAccessPort;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcLessonRepository implements LessonRepository, LessonAccessPort {
    private static final String OWN_PRIVATE = " FROM listening_lessons WHERE owner_user_id = ?"
            + " AND scope = 'PRIVATE' AND status <> 'DELETED'";
    private final JdbcTemplate jdbc;

    public JdbcLessonRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockOwner(UUID owner) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", result -> {},
                "listening:lesson:" + owner);
    }

    @Override
    public Optional<Lesson> findOwnedPrivate(UUID owner, UUID id, boolean lock) {
        return jdbc.query("SELECT *" + OWN_PRIVATE + " AND lesson_id = ?" + (lock ? " FOR UPDATE" : ""),
                JdbcLessonRepository::map, owner, id).stream().findFirst();
    }

    @Override
    public Optional<AttachedLesson> findLiveLessonByMedia(UUID mediaId) {
        return jdbc.query("SELECT lesson_id FROM listening_lessons WHERE media_id = ? AND status <> 'DELETED'",
                (rs, row) -> new AttachedLesson(rs.getObject(1, UUID.class)), mediaId).stream().findFirst();
    }

    @Override
    public Optional<LessonBinding> playbackBinding(UUID lessonId) {
        return jdbc.query("SELECT media_id, owner_user_id, scope, status FROM listening_lessons WHERE lesson_id = ?",
                (rs, row) -> new LessonBinding(rs.getObject("media_id", UUID.class),
                        rs.getObject("owner_user_id", UUID.class), rs.getString("scope"),
                        LessonPlaybackState.valueOf(rs.getString("status"))), lessonId).stream().findFirst();
    }

    @Override
    public long count(UUID owner, LessonPlaybackState status) {
        return jdbc.queryForObject("SELECT count(*)" + OWN_PRIVATE + statusFilter(status), Long.class,
                status == null ? new Object[]{owner} : new Object[]{owner, status.name()});
    }

    @Override
    public List<Lesson> mine(UUID owner, LessonPlaybackState status, long offset, int size) {
        return jdbc.query("SELECT *" + OWN_PRIVATE + statusFilter(status)
                        + " ORDER BY updated_at DESC, lesson_id DESC LIMIT ? OFFSET ?", JdbcLessonRepository::map,
                status == null ? new Object[]{owner, size, offset} : new Object[]{owner, status.name(), size, offset});
    }

    private static String statusFilter(LessonPlaybackState status) {
        return status == null ? "" : " AND status = ?";
    }

    @Override
    public List<Lesson> summaries(UUID owner, List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Object[] arguments = new Object[ids.size() + 1];
        arguments[0] = owner;
        for (int index = 0; index < ids.size(); index++) {
            arguments[index + 1] = ids.get(index);
        }
        return jdbc.query("SELECT *" + OWN_PRIVATE + " AND status = 'PUBLISHED' AND lesson_id IN ("
                + String.join(",", Collections.nCopies(ids.size(), "?")) + ") ORDER BY lesson_id",
                JdbcLessonRepository::map, arguments);
    }

    @Override
    public void insert(Lesson lesson) {
        Lesson.Metadata metadata = lesson.metadata();
        Lesson.Source source = lesson.source();
        jdbc.update("""
                INSERT INTO listening_lessons (lesson_id, owner_user_id, scope, status, source_type, media_id,
                    youtube_video_id, youtube_embed_checked_at, youtube_embeddable, youtube_embed_reason,
                    title, description, topic, level, rights_confirmed_at, version, created_at, updated_at, published_at)
                VALUES (?, ?, 'PRIVATE', 'PUBLISHED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, lesson.id(), lesson.owner(), source.type().name(), source.mediaId(), source.youtubeVideoId(),
                time(source.checkedAt()), embed(source), reason(source), metadata.title(), metadata.description(),
                metadata.topic(), metadata.level(), time(lesson.createdAt()), lesson.version(),
                time(lesson.createdAt()), time(lesson.updatedAt()), time(lesson.publishedAt()));
    }

    @Override
    public void update(Lesson lesson) {
        Lesson.Metadata metadata = lesson.metadata();
        Lesson.Source source = lesson.source();
        jdbc.update("""
                UPDATE listening_lessons SET source_type = ?, media_id = ?, youtube_video_id = ?,
                    youtube_embed_checked_at = ?, youtube_embeddable = ?, youtube_embed_reason = ?,
                    title = ?, description = ?, topic = ?, level = ?, version = ?, updated_at = ?
                WHERE lesson_id = ?
                """, source.type().name(), source.mediaId(), source.youtubeVideoId(), time(source.checkedAt()),
                embed(source), reason(source), metadata.title(), metadata.description(), metadata.topic(),
                metadata.level(), lesson.version(), time(lesson.updatedAt()), lesson.id());
    }

    @Override
    public void delete(UUID id, Instant now) {
        jdbc.update("""
                UPDATE listening_lessons SET status = 'DELETED', version = version + 1,
                    updated_at = ?, deleted_at = ? WHERE lesson_id = ?
                """, time(now), time(now), id);
        jdbc.update("DELETE FROM listening_transcript_segments WHERE lesson_id = ?", id);
    }

    @Override
    public int segmentCount(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM listening_transcript_segments WHERE lesson_id = ?",
                Integer.class, id);
    }

    @Override
    public List<Lesson.Segment> transcript(UUID id) {
        return jdbc.query("""
                SELECT start_ms, end_ms, text FROM listening_transcript_segments WHERE lesson_id = ? ORDER BY seq
                """, (rs, row) -> new Lesson.Segment(rs.getInt("start_ms"), rs.getInt("end_ms"),
                rs.getString("text")), id);
    }

    @Override
    public void replaceTranscript(UUID id, List<Lesson.Segment> segments) {
        jdbc.update("DELETE FROM listening_transcript_segments WHERE lesson_id = ?", id);
        if (!segments.isEmpty()) {
            List<Object[]> rows = new java.util.ArrayList<>(segments.size());
            for (int index = 0; index < segments.size(); index++) {
                Lesson.Segment segment = segments.get(index);
                rows.add(new Object[]{id, index, segment.startMs(), segment.endMs(), segment.text()});
            }
            jdbc.batchUpdate("""
                    INSERT INTO listening_transcript_segments (lesson_id, seq, start_ms, end_ms, text)
                    VALUES (?, ?, ?, ?, ?)
                    """, rows);
        }
    }

    private static Lesson map(ResultSet rs, int row) throws SQLException {
        Boolean embed = rs.getObject("youtube_embeddable", Boolean.class);
        String reason = rs.getString("youtube_embed_reason");
        var result = embed == null ? null : new YoutubeVideoStatusChecker.Result(embed,
                reason == null ? null : YoutubeVideoStatusChecker.Reason.valueOf(reason));
        var source = new Lesson.Source(Lesson.SourceType.valueOf(rs.getString("source_type")),
                rs.getObject("media_id", UUID.class), rs.getString("youtube_video_id"), result,
                instant(rs, "youtube_embed_checked_at"));
        var metadata = new Lesson.Metadata(rs.getString("title"), rs.getString("description"),
                rs.getString("topic"), rs.getString("level"));
        return new Lesson(rs.getObject("lesson_id", UUID.class), rs.getObject("owner_user_id", UUID.class),
                rs.getString("scope"), LessonPlaybackState.valueOf(rs.getString("status")), metadata, source,
                rs.getLong("version"), instant(rs, "created_at"), instant(rs, "updated_at"), instant(rs, "published_at"));
    }

    private static Boolean embed(Lesson.Source source) {
        return source.youtubeStatus() == null ? null : source.youtubeStatus().embed();
    }

    private static String reason(Lesson.Source source) {
        return source.youtubeStatus() == null || source.youtubeStatus().reason() == null
                ? null : source.youtubeStatus().reason().name();
    }

    private static Instant instant(ResultSet rs, String field) throws SQLException {
        OffsetDateTime value = rs.getObject(field, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
