package com.toeic.interaction.game.core;

import static com.toeic.interaction.game.core.GameRules.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.toeic.interaction.game.core.GameStore.Award;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameService {
    private final GameStore store;
    private final Clock clock;

    public GameService(GameStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Transactional
    public void award(Award award) {
        if (!store.markProcessed(award.eventId())) {
            return;
        }
        UUID learner = award.learnerId();
        store.lockLearner(learner);
        if (store.hasActivity(award.activityKey())) {
            return;
        }

        Instant now = clock.instant();
        LocalDate day = award.occurredAt().atZone(ZONE).toLocalDate();
        LocalDate today = now.atZone(ZONE).toLocalDate();
        int granted = store.reserveXp(learner, day, award.source(), award.requestedXp());
        store.append(award, granted, day, now);
        var state = store.state(learner);
        long total = state.totalXp() + granted;
        store.setTotal(learner, total, level(total), now);

        if (!award.occurredAt().isBefore(now.minus(ACTIVE_DAY_WINDOW))) {
            store.addActiveDay(learner, day);
            store.cacheStreak(learner, store.streak(learner, today));
        }
        if (store.dailyXp(learner, day) >= state.dailyGoalXp() && store.claimGoal(learner, day, now)) {
            String key = "daily.goal:" + learner + ":" + day;
            var bonus = new Award(GameEventIds.forActivity(key), learner, key, Source.DAILY_GOAL,
                    award.occurredAt(), GOAL_REWARD);
            store.append(bonus, GOAL_REWARD, day, now);
            total += GOAL_REWARD;
            store.setTotal(learner, total, level(total), now);
        }
        grantBadges(learner, level(total), today, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void awardListening(UUID learner, UUID attempt, Instant occurredAt, int score, int maxScore) {
        String key = "listening.exercise:" + learner + ":" + attempt;
        award(new Award(GameEventIds.forActivity(key), learner, key, Source.LISTENING_EXERCISE,
                occurredAt, listeningXp(score, maxScore)));
    }

    private void grantBadges(UUID learner, int level, LocalDate today, Instant now) {
        long reviews = store.activityCount(learner, Source.FLASHCARD);
        long listening = store.activityCount(learner, Source.LISTENING_EXERCISE);
        long goals = store.activityCount(learner, Source.DAILY_GOAL);
        int streak = store.streak(learner, today).longest();
        for (var badge : BadgeRule.values()) {
            long progress = switch (badge.metric) {
                case REVIEW -> reviews;
                case STREAK -> streak;
                case LISTENING -> listening;
                case GOAL -> goals;
                case LEVEL -> level;
            };
            if (progress >= badge.threshold) {
                store.awardBadge(learner, badge.name(), now);
            }
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Profile profile(UUID learner) {
        LocalDate today = clock.instant().atZone(ZONE).toLocalDate();
        var state = store.state(learner);
        var streak = store.streak(learner, today);
        long threshold = levelThreshold(state.level());
        return new Profile(state.totalXp(), state.level(), state.totalXp() - threshold,
                levelThreshold(state.level() + 1) - threshold, streak.current(), streak.longest(),
                store.dailyXp(learner, today), state.dailyGoalXp(), store.goalAwarded(learner, today),
                store.badges(learner));
    }

    @Transactional(readOnly = true)
    public List<GameStore.LedgerEntry> ledger(UUID learner, int page, int size) {
        return store.ledger(learner, (long) page * size, size);
    }

    @Transactional(readOnly = true)
    public List<BadgeStatus> badges(UUID learner) {
        Map<String, Instant> awarded = store.badges(learner).stream()
                .collect(Collectors.toMap(GameStore.Badge::code, GameStore.Badge::awardedAt));
        return Arrays.stream(BadgeRule.values())
                .map(rule -> new BadgeStatus(rule.name(), awarded.containsKey(rule.name()), awarded.get(rule.name())))
                .toList();
    }

    @Transactional
    public void setGoal(UUID learner, int goal) {
        if (!GOALS.contains(goal)) {
            throw new IllegalArgumentException("Invalid daily XP goal");
        }
        store.lockLearner(learner);
        store.setGoal(learner, goal, clock.instant());
    }

    public record Profile(long totalXp, int level, long xpIntoLevel, long xpForNextLevel,
                          int currentStreak, int longestStreak, int todayXp, int dailyGoalXp,
                          boolean goalCompletedToday, List<GameStore.Badge> badges) {}
    public record BadgeStatus(String code, boolean unlocked, Instant awardedAt) {}

}
