package com.toeic.content.listening.data;

import com.toeic.content.listening.core.ExerciseQuestion;
import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.LessonAccessPort;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;

public final class JdbcLessonRepository implements LessonRepository, LessonAccessPort {
    private static final String OWNED = " FROM listening_lessons WHERE owner_user_id = ? AND status <> 'DELETED'";
    private static final String OWNED_SCOPE = OWNED + " AND scope = ?";
    private static final String PUBLISHED_CATALOG = "scope = 'CATALOG' AND status = 'PUBLISHED'";
    private static final String VALID_QUIZ = "q.published AND q.part BETWEEN 1 AND 4";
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
    public Optional<Lesson> findOwned(UUID owner, UUID id, boolean lock) {
        return jdbc.query("SELECT *" + OWNED + " AND lesson_id = ?" + (lock ? " FOR UPDATE" : ""),
                JdbcLessonRepository::map, owner, id).stream().findFirst();
    }

    @Override
    public Optional<Lesson> findReadable(UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM listening_lessons WHERE lesson_id = ? AND ("
                        + PUBLISHED_CATALOG + " OR (owner_user_id = ? AND status <> 'DELETED'"
                        + " AND (scope = 'PRIVATE' OR status IN ('DRAFT', 'ARCHIVED'))))",
                JdbcLessonRepository::map, id, actor).stream().findFirst();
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
    public long count(UUID owner, String scope, LessonPlaybackState status) {
        return jdbc.queryForObject("SELECT count(*)" + OWNED_SCOPE + statusFilter(status), Long.class,
                status == null ? new Object[]{owner, scope} : new Object[]{owner, scope, status.name()});
    }

    @Override
    public long countActiveCatalog(UUID owner) {
        return jdbc.queryForObject("SELECT count(*)" + OWNED
                + " AND scope = 'CATALOG' AND status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')", Long.class, owner);
    }

    @Override
    public List<Lesson> mine(UUID owner, String scope, LessonPlaybackState status, long offset, int size) {
        return jdbc.query("SELECT *" + OWNED_SCOPE + statusFilter(status)
                        + " ORDER BY updated_at DESC, lesson_id DESC LIMIT ? OFFSET ?", JdbcLessonRepository::map,
                status == null ? new Object[]{owner, scope, size, offset}
                        : new Object[]{owner, scope, status.name(), size, offset});
    }

    private static String statusFilter(LessonPlaybackState status) {
        return status == null ? "" : " AND status = ?";
    }

    @Override
    public List<CatalogEntry> catalog(CatalogFilter filter, long offset, int size) {
        var args = new ArrayList<>();
        String where = catalogWhere(filter, args);
        args.add(size);
        args.add(offset);
        return jdbc.query("""
                SELECT l.lesson_id, l.title, l.description, l.topic, l.level, l.source_type, l.published_at,
                    EXISTS (SELECT 1 FROM listening_transcript_segments t WHERE t.lesson_id = l.lesson_id)
                        AS has_transcript,
                    EXISTS (SELECT 1 FROM toeic_quizzes q WHERE q.quiz_id = l.linked_quiz_id
                        AND q.owner_user_id = l.owner_user_id AND %s) AS has_linked_quiz,
                    EXISTS (SELECT 1 FROM listening_exercise_questions e WHERE e.lesson_id = l.lesson_id)
                        AS has_exercises
                """.formatted(VALID_QUIZ) + where + " ORDER BY published_at DESC NULLS LAST, lesson_id LIMIT ? OFFSET ?",
                (rs, row) -> new CatalogEntry(rs.getObject("lesson_id", UUID.class), metadata(rs),
                        Lesson.SourceType.valueOf(rs.getString("source_type")), instant(rs, "published_at"),
                        rs.getBoolean("has_transcript"), rs.getBoolean("has_linked_quiz"),
                        rs.getBoolean("has_exercises")), args.toArray());
    }

    @Override
    public long countCatalog(CatalogFilter filter) {
        var args = new ArrayList<>();
        return jdbc.queryForObject("SELECT count(*)" + catalogWhere(filter, args), Long.class, args.toArray());
    }

    @Override
    public List<AdminEntry> adminLessons(AdminFilter filter, long offset, int size) {
        var args = new ArrayList<>();
        String where = adminWhere(filter, args);
        args.add(size);
        args.add(offset);
        return jdbc.query("""
                SELECT l.*, CASE WHEN l.source_type = 'UPLOAD' THEN m.size_bytes ELSE NULL END AS media_size_bytes
                FROM listening_lessons l
                LEFT JOIN listening_media m ON m.media_id = l.media_id
                """ + where + " ORDER BY l.updated_at DESC, l.lesson_id DESC LIMIT ? OFFSET ?",
                (rs, row) -> {
                    long rawSize = rs.getLong("media_size_bytes");
                    Long sizeBytes = rs.wasNull() ? null : rawSize;
                    return new AdminEntry(map(rs, row), sizeBytes);
                }, args.toArray());
    }

    @Override
    public long countAdminLessons(AdminFilter filter) {
        var args = new ArrayList<>();
        return jdbc.queryForObject("SELECT count(*) FROM listening_lessons l" + adminWhere(filter, args),
                Long.class, args.toArray());
    }

    private static String adminWhere(AdminFilter filter, List<Object> args) {
        var sql = new StringBuilder(" WHERE 1=1");
        if (filter.status() != null) {
            sql.append(" AND l.status = ?");
            args.add(filter.status().name());
        } else {
            sql.append(" AND l.status <> 'DELETED'");
        }
        if (filter.scope() != null) {
            sql.append(" AND l.scope = ?");
            args.add(filter.scope());
        }
        if (filter.ownerId() != null) {
            sql.append(" AND l.owner_user_id = ?");
            args.add(filter.ownerId());
        }
        if (filter.query() != null && !filter.query().isEmpty()) {
            sql.append(" AND l.title ILIKE ? ESCAPE '!'");
            args.add(literalContainsPattern(filter.query()));
        }
        return sql.toString();
    }

    @Override
    public Optional<Lesson> findById(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM listening_lessons WHERE lesson_id = ?" + (lock ? " FOR UPDATE" : ""),
                JdbcLessonRepository::map, id).stream().findFirst();
    }

    @Override
    public boolean takedown(UUID id, long expectedVersion, Instant now) {
        int rows = jdbc.update("""
                UPDATE listening_lessons
                SET status_before_takedown = status,
                    status = 'TAKEN_DOWN',
                    version = version + 1,
                    updated_at = ?
                WHERE lesson_id = ?
                  AND version = ?
                  AND status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')
                """, java.sql.Timestamp.from(now), id, expectedVersion);
        return rows == 1;
    }

    @Override
    public boolean restoreFromTakedown(UUID id, long expectedVersion, Instant now) {
        int rows = jdbc.update("""
                UPDATE listening_lessons
                SET status = status_before_takedown,
                    status_before_takedown = NULL,
                    version = version + 1,
                    updated_at = ?
                WHERE lesson_id = ?
                  AND version = ?
                  AND status = 'TAKEN_DOWN'
                  AND status_before_takedown IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')
                """, java.sql.Timestamp.from(now), id, expectedVersion);
        return rows == 1;
    }

    private static String catalogWhere(CatalogFilter filter, List<Object> args) {
        var sql = new StringBuilder(" FROM listening_lessons l WHERE " + PUBLISHED_CATALOG);
        if (filter.topic() != null) {
            sql.append(" AND topic = ?");
            args.add(filter.topic());
        }
        if (filter.level() != null) {
            sql.append(" AND level = ?");
            args.add(filter.level());
        }
        if (filter.source() != null) {
            sql.append(" AND source_type = ?");
            args.add(filter.source().name());
        }
        if (filter.query() != null && !filter.query().isEmpty()) {
            sql.append(" AND (title ILIKE ? ESCAPE '!' OR description ILIKE ? ESCAPE '!')");
            var pattern = literalContainsPattern(filter.query());
            args.add(pattern);
            args.add(pattern);
        }
        return sql.toString();
    }

    static String literalContainsPattern(String query) {
        // With an explicit escape character, backslashes are literal too.
        return "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    @Override
    public Optional<LinkedQuiz> linkedQuiz(UUID owner, UUID quiz, boolean lock) {
        if (quiz == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT q.quiz_id, q.title, q.part FROM toeic_quizzes q"
                        + " WHERE q.quiz_id = ? AND q.owner_user_id = ? AND " + VALID_QUIZ
                        + (lock ? " FOR SHARE" : ""),
                (rs, row) -> new LinkedQuiz(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3)),
                quiz, owner).stream().findFirst();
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
        return jdbc.query("SELECT * FROM listening_lessons WHERE status = 'PUBLISHED'"
                + " AND (scope = 'CATALOG' OR (scope = 'PRIVATE' AND owner_user_id = ?)) AND lesson_id IN ("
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
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, lesson.id(), lesson.owner(), lesson.scope(), lesson.status().name(),
                source.type().name(), source.mediaId(), source.youtubeVideoId(),
                time(source.checkedAt()), embed(source), reason(source), metadata.title(), metadata.description(),
                metadata.topic(), metadata.level(), time(lesson.rightsConfirmedAt()), lesson.version(),
                time(lesson.createdAt()), time(lesson.updatedAt()), time(lesson.publishedAt()));
    }

    @Override
    public void update(Lesson lesson) {
        Lesson.Metadata metadata = lesson.metadata();
        Lesson.Source source = lesson.source();
        jdbc.update("""
                UPDATE listening_lessons SET source_type = ?, media_id = ?, youtube_video_id = ?,
                    youtube_embed_checked_at = ?, youtube_embeddable = ?, youtube_embed_reason = ?,
                    title = ?, description = ?, topic = ?, level = ?, version = ?, updated_at = ?,
                    linked_quiz_id = ?, status = ?, published_at = ?
                WHERE lesson_id = ?
                """, source.type().name(), source.mediaId(), source.youtubeVideoId(), time(source.checkedAt()),
                embed(source), reason(source), metadata.title(), metadata.description(), metadata.topic(),
                metadata.level(), lesson.version(), time(lesson.updatedAt()), lesson.linkedQuizId(),
                lesson.status().name(), time(lesson.publishedAt()), lesson.id());
    }

    @Override
    public void delete(UUID id, Instant now) {
        jdbc.update("""
                UPDATE listening_lessons SET status = 'DELETED', version = version + 1,
                    updated_at = ?, deleted_at = ? WHERE lesson_id = ?
                """, time(now), time(now), id);
        jdbc.update("DELETE FROM listening_transcript_segments WHERE lesson_id = ?", id);
        deleteExerciseQuestions(id);
    }

    @Override
    public int exerciseQuestionCount(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM listening_exercise_questions WHERE lesson_id = ?",
                Integer.class, id);
    }

    @Override
    public List<ExerciseQuestion> exerciseQuestions(UUID id) {
        return jdbc.query("""
                SELECT question_id, position, prompt, option_a, option_b, option_c, option_d,
                    correct_choice, explanation, start_ms, end_ms
                FROM listening_exercise_questions WHERE lesson_id = ? ORDER BY position
                """, (rs, row) -> new ExerciseQuestion(rs.getObject("question_id", UUID.class),
                rs.getInt("position"), rs.getString("prompt"), new ExerciseQuestion.Options(rs.getString("option_a"),
                rs.getString("option_b"), rs.getString("option_c"), rs.getString("option_d")).asMap(),
                rs.getString("correct_choice"), rs.getString("explanation"), rs.getObject("start_ms", Integer.class),
                rs.getObject("end_ms", Integer.class)), id);
    }

    @Override
    public void replaceExerciseQuestions(UUID id, List<ExerciseQuestion> questions) {
        deleteExerciseQuestions(id);
        if (!questions.isEmpty()) {
            jdbc.execute("""
                    INSERT INTO listening_exercise_questions (question_id, lesson_id, position, prompt,
                        option_a, option_b, option_c, option_d, correct_choice, explanation, start_ms, end_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, (PreparedStatementCallback<Void>) statement -> {
                try {
                    // Bind directly so Spring's parameter trace does not record prompts or answers.
                    for (var question : questions) {
                        statement.setObject(1, question.questionId());
                        statement.setObject(2, id);
                        statement.setInt(3, question.position());
                        statement.setString(4, question.prompt());
                        statement.setString(5, question.options().get("A"));
                        statement.setString(6, question.options().get("B"));
                        statement.setString(7, question.options().get("C"));
                        statement.setString(8, question.options().get("D"));
                        statement.setString(9, question.correctChoice());
                        statement.setString(10, question.explanation());
                        statement.setObject(11, question.startMs(), Types.INTEGER);
                        statement.setObject(12, question.endMs(), Types.INTEGER);
                        statement.addBatch();
                    }
                    statement.executeBatch();
                } catch (SQLException e) {
                    // PostgreSQL may include failed row values in the exception.
                    throw new ListeningException(500, "INTERNAL_ERROR", "Could not save Listening exercises");
                }
                return null;
            });
        }
    }

    @Override
    public void updateExerciseVersion(UUID id, long version, Instant now) {
        jdbc.update("UPDATE listening_lessons SET version = ?, updated_at = ? WHERE lesson_id = ?",
                version, time(now), id);
    }

    private void deleteExerciseQuestions(UUID id) {
        jdbc.update("DELETE FROM listening_exercise_questions WHERE lesson_id = ?", id);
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
        return new Lesson(rs.getObject("lesson_id", UUID.class), rs.getObject("owner_user_id", UUID.class),
                rs.getString("scope"), LessonPlaybackState.valueOf(rs.getString("status")), metadata(rs), source,
                rs.getObject("linked_quiz_id", UUID.class), instant(rs, "rights_confirmed_at"),
                rs.getLong("version"), instant(rs, "created_at"), instant(rs, "updated_at"), instant(rs, "published_at"));
    }

    private static Lesson.Metadata metadata(ResultSet rs) throws SQLException {
        return new Lesson.Metadata(rs.getString("title"), rs.getString("description"),
                rs.getString("topic"), rs.getString("level"));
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
