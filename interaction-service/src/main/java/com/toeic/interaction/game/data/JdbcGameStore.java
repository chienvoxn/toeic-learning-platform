package com.toeic.interaction.game.data;

import static com.toeic.interaction.game.core.GameRules.DEFAULT_GOAL;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.toeic.interaction.game.core.GameRules.Source;
import com.toeic.interaction.game.core.GameStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcGameStore implements GameStore {
    private final JdbcTemplate jdbc;

    public JdbcGameStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markProcessed(UUID id) {
        return jdbc.update("INSERT INTO game_processed_events VALUES (?) ON CONFLICT DO NOTHING", id) == 1;
    }

    @Override
    public void lockLearner(UUID learner) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?::text, 65517))",
                (RowCallbackHandler) row -> {}, learner);
    }

    @Override
    public boolean hasActivity(String key) {
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM xp_ledger WHERE activity_key = ?)",
                Boolean.class, key);
    }

    @Override
    public int reserveXp(UUID learner, LocalDate day, Source source, int requested) {
        int cap = source.dailyCap();
        int amount = Math.min(requested, cap);
        int rows = jdbc.update("""
                INSERT INTO daily_xp (learner_id, day_local, source, xp) VALUES (?, ?, ?, ?)
                ON CONFLICT (learner_id, day_local, source) DO UPDATE
                SET xp = daily_xp.xp + EXCLUDED.xp
                WHERE daily_xp.xp + EXCLUDED.xp <= ?
                """, learner, day, source.name(), amount, cap);
        if (rows == 1) {
            return amount;
        }
        int remaining = jdbc.queryForObject("""
                SELECT ? - xp FROM daily_xp WHERE learner_id = ? AND day_local = ? AND source = ?
                """, Integer.class, cap, learner, day, source.name());
        jdbc.update("""
                UPDATE daily_xp SET xp = ? WHERE learner_id = ? AND day_local = ? AND source = ?
                """, cap, learner, day, source.name());
        return remaining;
    }

    @Override
    public void append(Award award, int granted, LocalDate day, Instant now) {
        jdbc.update("""
                INSERT INTO xp_ledger (ledger_id, learner_id, event_id, activity_key, source,
                                       xp_awarded, day_local, occurred_at, awarded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), award.learnerId(), award.eventId(), award.activityKey(), award.source().name(),
                granted, day, Timestamp.from(award.occurredAt()), Timestamp.from(now));
    }

    @Override
    public State state(UUID learner) {
        return jdbc.query("SELECT total_xp, level, daily_goal_xp FROM learner_game_state WHERE learner_id = ?",
                (row, i) -> new State(row.getLong(1), row.getInt(2), row.getInt(3)), learner)
                .stream().findFirst().orElse(new State(0, 1, DEFAULT_GOAL));
    }

    @Override
    public void setTotal(UUID learner, long total, int level, Instant now) {
        jdbc.update("""
                INSERT INTO learner_game_state (learner_id, total_xp, level, daily_goal_xp, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (learner_id) DO UPDATE SET total_xp = EXCLUDED.total_xp, level = EXCLUDED.level,
                    updated_at = EXCLUDED.updated_at, version = learner_game_state.version + 1
                """, learner, total, level, DEFAULT_GOAL, Timestamp.from(now));
    }

    @Override
    public void addActiveDay(UUID learner, LocalDate day) {
        jdbc.update("INSERT INTO learner_active_day VALUES (?, ?) ON CONFLICT DO NOTHING", learner, day);
    }

    @Override
    public Streak streak(UUID learner, LocalDate today) {
        return jdbc.queryForObject("""
                WITH numbered AS (
                    SELECT day_local, day_local - row_number() OVER (ORDER BY day_local)::integer AS island
                    FROM learner_active_day WHERE learner_id = ? AND day_local <= ?
                ), runs AS (
                    SELECT count(*) AS length, max(day_local) AS ending FROM numbered GROUP BY island
                )
                SELECT coalesce(max(length) FILTER (WHERE ending >= ?), 0),
                       coalesce(max(length), 0), max(ending) FROM runs
                """, (row, i) -> new Streak(row.getInt(1), row.getInt(2), row.getObject(3, LocalDate.class)),
                learner, today, today.minusDays(1));
    }

    @Override
    public void cacheStreak(UUID learner, Streak streak) {
        jdbc.update("""
                UPDATE learner_game_state SET current_streak = ?, longest_streak = ?, last_active_day = ?
                WHERE learner_id = ?
                """, streak.current(), streak.longest(), streak.lastActiveDay(), learner);
    }

    @Override
    public int dailyXp(UUID learner, LocalDate day) {
        return jdbc.queryForObject("SELECT coalesce(sum(xp), 0) FROM daily_xp WHERE learner_id = ? AND day_local = ?",
                Integer.class, learner, day);
    }

    @Override
    public boolean goalAwarded(UUID learner, LocalDate day) {
        return jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM daily_goal_award WHERE learner_id = ? AND day_local = ?)
                """, Boolean.class, learner, day);
    }

    @Override
    public boolean claimGoal(UUID learner, LocalDate day, Instant now) {
        return jdbc.update("INSERT INTO daily_goal_award VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                learner, day, Timestamp.from(now)) == 1;
    }

    @Override
    public long activityCount(UUID learner, Source source) {
        return jdbc.queryForObject("SELECT count(*) FROM xp_ledger WHERE learner_id = ? AND source = ?",
                Long.class, learner, source.name());
    }

    @Override
    public void awardBadge(UUID learner, String code, Instant now) {
        jdbc.update("INSERT INTO learner_badge VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                learner, code, Timestamp.from(now));
    }

    @Override
    public List<Badge> badges(UUID learner) {
        return jdbc.query("""
                SELECT badge_code, awarded_at FROM learner_badge WHERE learner_id = ? ORDER BY awarded_at, badge_code
                """, (row, i) -> new Badge(row.getString(1), row.getTimestamp(2).toInstant()), learner);
    }

    @Override
    public List<LedgerEntry> ledger(UUID learner, long offset, int size) {
        return jdbc.query("""
                SELECT source, xp_awarded, day_local, occurred_at, awarded_at FROM xp_ledger
                WHERE learner_id = ? ORDER BY awarded_at DESC, ledger_id DESC LIMIT ? OFFSET ?
                """, (row, i) -> new LedgerEntry(Source.valueOf(row.getString(1)), row.getInt(2),
                row.getObject(3, LocalDate.class), row.getTimestamp(4).toInstant(), row.getTimestamp(5).toInstant()),
                learner, size, offset);
    }

    @Override
    public void setGoal(UUID learner, int goal, Instant now) {
        jdbc.update("""
                INSERT INTO learner_game_state (learner_id, daily_goal_xp, updated_at) VALUES (?, ?, ?)
                ON CONFLICT (learner_id) DO UPDATE SET daily_goal_xp = EXCLUDED.daily_goal_xp,
                    updated_at = EXCLUDED.updated_at, version = learner_game_state.version + 1
                """, learner, goal, Timestamp.from(now));
    }
}
