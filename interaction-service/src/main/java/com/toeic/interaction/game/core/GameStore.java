package com.toeic.interaction.game.core;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.toeic.interaction.game.core.GameRules.Source;

public interface GameStore {
    record Award(UUID eventId, UUID learnerId, String activityKey, Source source, Instant occurredAt, int requestedXp) {}
    record Streak(int current, int longest, LocalDate lastActiveDay) {}
    record State(long totalXp, int level, int dailyGoalXp) {}
    record Badge(String code, Instant awardedAt) {}
    record LedgerEntry(Source source, int xpAwarded, LocalDate dayLocal, Instant occurredAt, Instant awardedAt) {}

    boolean markProcessed(UUID eventId);
    void lockLearner(UUID learnerId);
    boolean hasActivity(String activityKey);
    int reserveXp(UUID learnerId, LocalDate day, Source source, int requested);
    void append(Award award, int granted, LocalDate day, Instant now);
    State state(UUID learnerId);
    void setTotal(UUID learnerId, long total, int level, Instant now);
    void addActiveDay(UUID learnerId, LocalDate day);
    Streak streak(UUID learnerId, LocalDate today);
    void cacheStreak(UUID learnerId, Streak streak);
    int dailyXp(UUID learnerId, LocalDate day);
    boolean goalAwarded(UUID learnerId, LocalDate day);
    boolean claimGoal(UUID learnerId, LocalDate day, Instant now);
    long activityCount(UUID learnerId, Source source);
    void awardBadge(UUID learnerId, String code, Instant now);
    List<Badge> badges(UUID learnerId);
    List<LedgerEntry> ledger(UUID learnerId, long offset, int size);
    void setGoal(UUID learnerId, int goal, Instant now);
}
