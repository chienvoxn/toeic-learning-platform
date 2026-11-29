package com.toeic.vocabulary.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

public final class SpacedRepetitionEngine {
    public static final String ALGORITHM_VERSION = "SM2-TOEIC-v1";
    public static final BigDecimal INITIAL_EASE = new BigDecimal("2.50");
    public static final BigDecimal MIN_EASE = new BigDecimal("1.30");
    public static final BigDecimal MAX_EASE = new BigDecimal("3.00");
    public static final int MAX_INTERVAL_DAYS = 365;
    public static final Duration RELEARN_DELAY = Duration.ofMinutes(10);
    public static final long RELEARN_SECONDS = 600L;
    public static final long SECONDS_PER_DAY = 86400L;

    public SrsScheduleResult schedule(SrsSnapshot current, ReviewRating rating, Instant now) {
        BigDecimal ef = current.easeFactor();
        int n = current.repetitions();
        int interval = current.intervalDays();
        int lapses = current.lapseCount();
        int q = rating.quality();

        if (current.state() != CardLearningState.REVIEW || n == 0) {
            boolean wasRelearning = current.state() == CardLearningState.RELEARNING;
            return switch (rating) {
                case AGAIN -> new SrsScheduleResult(
                        wasRelearning ? CardLearningState.RELEARNING : CardLearningState.LEARNING,
                        clampEase(ef.subtract(new BigDecimal("0.20"))),
                        0, RELEARN_SECONDS, 0, 0, lapses,
                        now.plus(RELEARN_DELAY), "10 phút", q, ALGORITHM_VERSION
                );
                case HARD -> new SrsScheduleResult(
                        wasRelearning ? CardLearningState.RELEARNING : CardLearningState.LEARNING,
                        clampEase(ef.subtract(new BigDecimal("0.15"))),
                        1, SECONDS_PER_DAY, 0, 1, lapses,
                        now.plus(1, ChronoUnit.DAYS), "1 ngày", q, ALGORITHM_VERSION
                );
                case GOOD -> new SrsScheduleResult(
                        CardLearningState.REVIEW,
                        ef,
                        1, SECONDS_PER_DAY, 1, 0, lapses,
                        now.plus(1, ChronoUnit.DAYS), "1 ngày", q, ALGORITHM_VERSION
                );
                case EASY -> new SrsScheduleResult(
                        CardLearningState.REVIEW,
                        clampEase(ef.add(new BigDecimal("0.15"))),
                        4, 4 * SECONDS_PER_DAY, 2, 0, lapses,
                        now.plus(4, ChronoUnit.DAYS), "4 ngày", q, ALGORITHM_VERSION
                );
            };
        }

        // REVIEW branch (graduated, n >= 1)
        return switch (rating) {
            case AGAIN -> new SrsScheduleResult(
                    CardLearningState.RELEARNING,
                    clampEase(ef.subtract(new BigDecimal("0.20"))),
                    0, RELEARN_SECONDS, 0, 0, lapses + 1,
                    now.plus(RELEARN_DELAY), "10 phút", q, ALGORITHM_VERSION
            );
            case HARD -> {
                int nextI = clampInterval(Math.max(interval + 1, roundMultiply(interval, new BigDecimal("1.20"))));
                yield new SrsScheduleResult(
                        CardLearningState.REVIEW,
                        clampEase(ef.subtract(new BigDecimal("0.15"))),
                        nextI, nextI * SECONDS_PER_DAY, n + 1, 0, lapses,
                        now.plus(nextI, ChronoUnit.DAYS), nextI + " ngày", q, ALGORITHM_VERSION
                );
            }
            case GOOD -> {
                int nextI = (n == 1)
                        ? 3
                        : clampInterval(Math.max(interval + 1, roundMultiply(interval, ef)));
                yield new SrsScheduleResult(
                        CardLearningState.REVIEW,
                        ef,
                        nextI, nextI * SECONDS_PER_DAY, n + 1, 0, lapses,
                        now.plus(nextI, ChronoUnit.DAYS), nextI + " ngày", q, ALGORITHM_VERSION
                );
            }
            case EASY -> {
                int nextI = (n == 1)
                        ? 5
                        : clampInterval(Math.max(interval + 2,
                                roundMultiply(interval, ef.multiply(new BigDecimal("1.30")))));
                yield new SrsScheduleResult(
                        CardLearningState.REVIEW,
                        clampEase(ef.add(new BigDecimal("0.10"))),
                        nextI, nextI * SECONDS_PER_DAY, n + 1, 0, lapses,
                        now.plus(nextI, ChronoUnit.DAYS), nextI + " ngày", q, ALGORITHM_VERSION
                );
            }
        };
    }

    public SrsScheduleResult schedule(SrsSnapshot current, ReviewRating rating, Clock clock) {
        return schedule(current, rating, Instant.now(clock));
    }

    private static BigDecimal clampEase(BigDecimal val) {
        return val.max(MIN_EASE).min(MAX_EASE).setScale(2, RoundingMode.HALF_UP);
    }

    private static int clampInterval(int days) {
        return Math.max(1, Math.min(MAX_INTERVAL_DAYS, days));
    }

    private static int roundMultiply(int days, BigDecimal factor) {
        return BigDecimal.valueOf(days).multiply(factor)
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}
