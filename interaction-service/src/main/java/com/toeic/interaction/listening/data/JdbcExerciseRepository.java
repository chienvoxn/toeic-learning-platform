package com.toeic.interaction.listening.data;

import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.listening.core.ExerciseRepository;
import com.toeic.interaction.listening.core.ExerciseSnapshotPort.Question;
import com.toeic.interaction.listening.core.PageResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcExerciseRepository implements ExerciseRepository {
    private static final String SUBMITTED = """
            FROM listening_exercise_attempts WHERE user_id = ? AND status = 'SUBMITTED'
            """;
    private static final String NEWEST = " ORDER BY submitted_at DESC, attempt_id DESC";
    private static final RowMapper<Attempt> ATTEMPT = (rs, row) -> new Attempt(
            rs.getObject("attempt_id", UUID.class), rs.getObject("user_id", UUID.class),
            rs.getObject("lesson_id", UUID.class), rs.getLong("lesson_version"),
            rs.getString("lesson_title"), rs.getString("lesson_topic"), rs.getString("lesson_level"),
            Status.valueOf(rs.getString("status")), rs.getInt("total_questions"),
            rs.getObject("correct_count", Integer.class), instant(rs, "started_at"),
            instant(rs, "expires_at"), instant(rs, "submitted_at"));

    private final JdbcTemplate jdbc;
    private final GameService game;

    public JdbcExerciseRepository(JdbcTemplate jdbc, GameService game) {
        this.jdbc = jdbc;
        this.game = game;
    }

    @Override
    public void lockStart(UUID userId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('listening:exercise:user:' || ?::text, 0))",
                rs -> { }, userId);
    }

    @Override
    public Optional<Attempt> findActive(UUID userId, UUID lessonId) {
        return jdbc.query("""
                SELECT * FROM listening_exercise_attempts
                WHERE user_id = ? AND lesson_id = ? AND status = 'IN_PROGRESS'
                """, ATTEMPT, userId, lessonId).stream().findFirst();
    }

    @Override
    public Optional<Attempt> findOwned(UUID userId, UUID attemptId, boolean lock) {
        return jdbc.query("""
                SELECT * FROM listening_exercise_attempts WHERE user_id = ? AND attempt_id = ?
                """ + (lock ? " FOR UPDATE" : ""), ATTEMPT, userId, attemptId).stream().findFirst();
    }

    @Override
    public boolean expire(UUID attemptId, Instant now) {
        return jdbc.update("""
                UPDATE listening_exercise_attempts SET status = 'EXPIRED'
                WHERE attempt_id = ? AND status = 'IN_PROGRESS' AND expires_at <= ?
                """, attemptId, time(now)) == 1;
    }

    @Override
    public StartWindow startWindow(UUID userId, Instant cutoff) {
        return jdbc.queryForObject("""
                SELECT count(*) AS count, min(started_at) AS oldest
                FROM listening_exercise_attempts WHERE user_id = ? AND started_at > ?
                """, (rs, row) -> new StartWindow(rs.getLong("count"), instant(rs, "oldest")), userId, time(cutoff));
    }

    @Override
    public Optional<UUID> lastSubmittedIdAt(UUID userId, UUID lessonId, Instant submittedAt) {
        return jdbc.query("SELECT attempt_id " + SUBMITTED
                        + " AND lesson_id = ? AND submitted_at = ? ORDER BY attempt_id DESC LIMIT 1",
                (rs, row) -> rs.getObject(1, UUID.class), userId, lessonId, time(submittedAt)).stream().findFirst();
    }

    @Override
    public void insert(Attempt attempt, List<Question> questions) {
        jdbc.update("""
                INSERT INTO listening_exercise_attempts
                    (attempt_id, user_id, lesson_id, lesson_version, lesson_title, lesson_topic, lesson_level,
                     status, total_questions, started_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?, ?, ?)
                """, attempt.id(), attempt.userId(), attempt.lessonId(), attempt.lessonVersion(),
                attempt.lessonTitle(), attempt.lessonTopic(), attempt.lessonLevel(), attempt.totalQuestions(),
                time(attempt.startedAt()), time(attempt.expiresAt()));
        jdbc.batchUpdate("""
                INSERT INTO listening_exercise_answers
                    (attempt_id, position, question_id, prompt, option_a, option_b, option_c, option_d,
                     correct_choice, explanation, start_ms, end_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, questions.stream().map(question -> new Object[] {
                    attempt.id(), question.position(), question.questionId(), question.prompt(),
                    question.options().get("A"), question.options().get("B"), question.options().get("C"),
                    question.options().get("D"), question.correctChoice(), question.explanation(),
                    question.startMs(), question.endMs()
                }).toList());
    }

    @Override
    public List<Answer> answers(UUID attemptId) {
        return jdbc.query("""
                SELECT * FROM listening_exercise_answers WHERE attempt_id = ? ORDER BY position
                """, (rs, row) -> {
            String a = rs.getString("option_a");
            String b = rs.getString("option_b");
            String c = rs.getString("option_c");
            String d = rs.getString("option_d");
            Map<String, String> options = d == null ? Map.of("A", a, "B", b, "C", c)
                    : Map.of("A", a, "B", b, "C", c, "D", d);
            Question question = new Question(rs.getObject("question_id", UUID.class), rs.getInt("position"),
                    rs.getString("prompt"), options, rs.getString("correct_choice"), rs.getString("explanation"),
                    rs.getObject("start_ms", Integer.class), rs.getObject("end_ms", Integer.class));
            return new Answer(question, rs.getString("chosen_choice"), rs.getObject("is_correct", Boolean.class));
        }, attemptId);
    }

    @Override
    public boolean submit(UUID attemptId, Instant now, int correctCount) {
        return jdbc.update("""
                UPDATE listening_exercise_attempts SET status = 'SUBMITTED', submitted_at = ?, correct_count = ?
                WHERE attempt_id = ? AND status = 'IN_PROGRESS' AND expires_at > ?
                """, time(now), correctCount, attemptId, time(now)) == 1;
    }

    @Override
    public void saveGrades(UUID attemptId, List<Answer> answers) {
        jdbc.batchUpdate("""
                UPDATE listening_exercise_answers SET chosen_choice = ?, is_correct = ?
                WHERE attempt_id = ? AND position = ?
                """, answers.stream().map(answer -> new Object[] {
                    answer.chosen(), answer.correct(), attemptId, answer.question().position()
                }).toList());
        Attempt graded = jdbc.queryForObject("""
                SELECT * FROM listening_exercise_attempts WHERE attempt_id = ? AND status = 'SUBMITTED'
                """, ATTEMPT, attemptId);
        game.awardListening(graded.userId(), attemptId, graded.submittedAt(),
                graded.correctCount(), graded.totalQuestions());
    }

    @Override
    public void retain(UUID userId, UUID lessonId, int maximum) {
        jdbc.update("""
                DELETE FROM listening_exercise_attempts WHERE attempt_id IN (
                    SELECT attempt_id
                """ + SUBMITTED + " AND lesson_id = ?" + NEWEST + " OFFSET ?)",
                userId, lessonId, maximum);
    }

    @Override
    public PageResult<Attempt> history(UUID userId, UUID lessonId, int page, int size) {
        String filter = SUBMITTED + (lessonId == null ? "" : " AND lesson_id = ?");
        Object[] filters = lessonId == null ? new Object[] {userId} : new Object[] {userId, lessonId};
        long total = jdbc.queryForObject("SELECT count(*) " + filter, Long.class, filters);
        List<Attempt> items = lessonId == null
                ? jdbc.query("SELECT * " + filter + NEWEST + " LIMIT ? OFFSET ?", ATTEMPT,
                        userId, size, (long) page * size)
                : jdbc.query("SELECT * " + filter + NEWEST + " LIMIT ? OFFSET ?", ATTEMPT,
                        userId, lessonId, size, (long) page * size);
        return new PageResult<>(items, total, page, size);
    }

    @Override
    public List<Attempt> submitted(UUID userId) {
        return jdbc.query("SELECT * " + SUBMITTED + NEWEST, ATTEMPT, userId);
    }

    @Override
    public int cleanupBatch(Instant now, Instant purgeBefore, int batchSize) {
        return jdbc.queryForObject("""
                WITH candidates AS (
                    SELECT attempt_id, status
                    FROM listening_exercise_attempts
                    WHERE (status = 'IN_PROGRESS' AND expires_at <= ?)
                       OR (status = 'EXPIRED' AND expires_at < ?)
                    ORDER BY expires_at, attempt_id LIMIT ? FOR UPDATE SKIP LOCKED
                ), expired AS (
                    UPDATE listening_exercise_attempts AS a SET status = 'EXPIRED'
                    FROM candidates AS c WHERE a.attempt_id = c.attempt_id AND c.status = 'IN_PROGRESS'
                        AND a.status = 'IN_PROGRESS' AND a.expires_at <= ?
                    RETURNING a.attempt_id
                ), purged AS (
                    DELETE FROM listening_exercise_attempts AS a USING candidates AS c
                    WHERE a.attempt_id = c.attempt_id AND c.status = 'EXPIRED'
                        AND a.status = 'EXPIRED' AND a.expires_at < ?
                    RETURNING a.attempt_id
                )
                SELECT (SELECT count(*) FROM expired) + (SELECT count(*) FROM purged)
                """, Integer.class, time(now), time(purgeBefore), batchSize, time(now), time(purgeBefore));
    }

    private static OffsetDateTime time(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String field) throws SQLException {
        OffsetDateTime dateTime = rs.getObject(field, OffsetDateTime.class);
        return dateTime == null ? null : dateTime.toInstant();
    }
}
