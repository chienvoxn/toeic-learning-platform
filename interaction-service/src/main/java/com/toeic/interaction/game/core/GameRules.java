package com.toeic.interaction.game.core;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Set;

public final class GameRules {
    public static final ZoneId ZONE = ZoneId.of("Asia/Saigon");
    public static final Duration ACTIVE_DAY_WINDOW = Duration.ofHours(48);
    public static final int DEFAULT_GOAL = 50;
    public static final Set<Integer> GOALS = Set.of(20, DEFAULT_GOAL, 100);
    public static final int GOAL_REWARD = 25;
    private static final int LEVEL_FACTOR = 50;

    private GameRules() {}

    public enum Source {
        FLASHCARD(150), LISTENING_EXERCISE(120), DAILY_GOAL(0);

        private final int dailyCap;

        Source(int dailyCap) {
            this.dailyCap = dailyCap;
        }

        public int dailyCap() {
            return dailyCap;
        }
    }

    enum BadgeMetric { REVIEW, STREAK, LISTENING, GOAL, LEVEL }

    enum BadgeRule {
        FIRST_REVIEW(BadgeMetric.REVIEW, 1), REVIEWS_100(BadgeMetric.REVIEW, 100),
        REVIEWS_1000(BadgeMetric.REVIEW, 1000), STREAK_3(BadgeMetric.STREAK, 3),
        STREAK_7(BadgeMetric.STREAK, 7), STREAK_30(BadgeMetric.STREAK, 30),
        FIRST_LISTENING_EXERCISE(BadgeMetric.LISTENING, 1), LISTENING_10(BadgeMetric.LISTENING, 10),
        DAILY_GOAL_7(BadgeMetric.GOAL, 7), LEVEL_5(BadgeMetric.LEVEL, 5), LEVEL_10(BadgeMetric.LEVEL, 10);

        final BadgeMetric metric;
        final int threshold;

        BadgeRule(BadgeMetric metric, int threshold) {
            this.metric = metric;
            this.threshold = threshold;
        }
    }

    public static int flashcardXp(boolean wasNew) {
        return wasNew ? 8 : 5;
    }

    public static int listeningXp(int score, int maxScore) {
        return 20 + (100L * score >= 80L * maxScore ? 10 : 0);
    }

    public static long levelThreshold(int level) {
        return (long) LEVEL_FACTOR * level * (level - 1);
    }

    public static int level(long totalXp) {
        int candidate = (int) ((1 + Math.sqrt(1 + 4.0 * totalXp / LEVEL_FACTOR)) / 2);
        while (levelThreshold(candidate) > totalXp) {
            candidate--;
        }
        while (levelThreshold(candidate + 1) <= totalXp) {
            candidate++;
        }
        return candidate;
    }
}
