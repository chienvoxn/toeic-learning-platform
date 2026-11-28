package com.toeic.vocabulary.core;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SpacedRepetitionEngineTest {

    private SpacedRepetitionEngine engine;
    private Clock fixedClock;
    private Instant now;

    @BeforeEach
    void setUp() {
        engine = new SpacedRepetitionEngine();
        now = Instant.parse("2026-11-29T00:00:00Z");
        fixedClock = Clock.fixed(now, ZoneOffset.UTC);
    }

    @Test
    @DisplayName("Initial card rating AGAIN: transitions to LEARNING, EF -0.20, lapseCount stays 0")
    void initialCardAgain() {
        SrsSnapshot initial = SrsSnapshot.initial();
        SrsScheduleResult result = engine.schedule(initial, ReviewRating.AGAIN, fixedClock);

        assertEquals(CardLearningState.LEARNING, result.nextState());
        assertEquals(0, result.nextRepetitions());
        assertEquals(0, result.nextIntervalDays());
        assertEquals(600L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount(), "Lapse count MUST NOT increment on ungraduated card");
        assertEquals(new BigDecimal("2.30"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofMinutes(10)), result.dueAt());
        assertEquals("10 phút", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Initial card rating HARD: transitions to LEARNING, interval 1d, lapseCount stays 0")
    void initialCardHard() {
        SrsSnapshot initial = SrsSnapshot.initial();
        SrsScheduleResult result = engine.schedule(initial, ReviewRating.HARD, fixedClock);

        assertEquals(CardLearningState.LEARNING, result.nextState());
        assertEquals(0, result.nextRepetitions());
        assertEquals(1, result.nextLearningStep());
        assertEquals(1, result.nextIntervalDays());
        assertEquals(86400L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount());
        assertEquals(new BigDecimal("2.35"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofDays(1)), result.dueAt());
        assertEquals("1 ngày", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Initial card rating GOOD: graduates to REVIEW, interval 1d, repetitions=1")
    void initialCardGood() {
        SrsSnapshot initial = SrsSnapshot.initial();
        SrsScheduleResult result = engine.schedule(initial, ReviewRating.GOOD, fixedClock);

        assertEquals(CardLearningState.REVIEW, result.nextState());
        assertEquals(1, result.nextRepetitions());
        assertEquals(0, result.nextLearningStep());
        assertEquals(1, result.nextIntervalDays());
        assertEquals(86400L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount());
        assertEquals(new BigDecimal("2.50"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofDays(1)), result.dueAt());
        assertEquals("1 ngày", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Initial card rating EASY: fast-track graduates to REVIEW, interval 4d, repetitions=2, EF +0.15")
    void initialCardEasy() {
        SrsSnapshot initial = SrsSnapshot.initial();
        SrsScheduleResult result = engine.schedule(initial, ReviewRating.EASY, fixedClock);

        assertEquals(CardLearningState.REVIEW, result.nextState());
        assertEquals(2, result.nextRepetitions());
        assertEquals(0, result.nextLearningStep());
        assertEquals(4, result.nextIntervalDays());
        assertEquals(345600L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount());
        assertEquals(new BigDecimal("2.65"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofDays(4)), result.dueAt());
        assertEquals("4 ngày", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Graduated card (n=1, I=1) rating GOOD: interval becomes 3 days")
    void graduatedCardFirstGood() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("2.50"), 1, 1, 0, 0);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.GOOD, fixedClock);

        assertEquals(CardLearningState.REVIEW, result.nextState());
        assertEquals(2, result.nextRepetitions());
        assertEquals(3, result.nextIntervalDays());
        assertEquals(259200L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount());
        assertEquals(new BigDecimal("2.50"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofDays(3)), result.dueAt());
        assertEquals("3 ngày", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Graduated card (n=2, I=3) rating GOOD: interval = round(3 * 2.50) = 8 days")
    void graduatedCardSecondGood() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("2.50"), 3, 2, 0, 0);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.GOOD, fixedClock);

        assertEquals(CardLearningState.REVIEW, result.nextState());
        assertEquals(3, result.nextRepetitions());
        assertEquals(8, result.nextIntervalDays());
        assertEquals(8 * 86400L, result.intervalDurationSeconds());
        assertEquals(0, result.nextLapseCount());
        assertEquals(new BigDecimal("2.50"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofDays(8)), result.dueAt());
        assertEquals("8 ngày", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Graduated card rating AGAIN: drops to RELEARNING, lapseCount increments by 1")
    void graduatedCardLapseAgain() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("2.50"), 8, 3, 0, 0);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.AGAIN, fixedClock);

        assertEquals(CardLearningState.RELEARNING, result.nextState());
        assertEquals(0, result.nextRepetitions());
        assertEquals(0, result.nextIntervalDays());
        assertEquals(600L, result.intervalDurationSeconds());
        assertEquals(1, result.nextLapseCount(), "Lapse count MUST increment exactly once when dropping from REVIEW");
        assertEquals(new BigDecimal("2.30"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofMinutes(10)), result.dueAt());
        assertEquals("10 phút", result.humanIntervalLabel());
    }

    @Test
    @DisplayName("Subsequent AGAIN while already in RELEARNING: lapseCount does NOT increment again")
    void subsequentAgainInRelearningDoesNotIncrementLapse() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.RELEARNING, new BigDecimal("2.30"), 0, 0, 0, 1);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.AGAIN, fixedClock);

        assertEquals(CardLearningState.RELEARNING, result.nextState());
        assertEquals(0, result.nextRepetitions());
        assertEquals(1, result.nextLapseCount(), "Lapse count MUST remain 1 on consecutive AGAIN in RELEARNING");
        assertEquals(new BigDecimal("2.10"), result.nextEaseFactor());
        assertEquals(now.plus(Duration.ofMinutes(10)), result.dueAt());
    }

    @Test
    @DisplayName("Ease factor clamps at minimum 1.30")
    void easeFactorFloorClamp() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("1.40"), 5, 2, 0, 2);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.AGAIN, fixedClock);

        assertEquals(new BigDecimal("1.30"), result.nextEaseFactor(), "EF must clamp at 1.30 floor");
    }

    @Test
    @DisplayName("Ease factor clamps at maximum 3.00")
    void easeFactorCeilingClamp() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("2.95"), 10, 4, 0, 0);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.EASY, fixedClock);

        assertEquals(new BigDecimal("3.00"), result.nextEaseFactor(), "EF must clamp at 3.00 ceiling");
    }

    @Test
    @DisplayName("Interval clamps at maximum 365 days")
    void maxIntervalCap() {
        SrsSnapshot snapshot = new SrsSnapshot(CardLearningState.REVIEW, new BigDecimal("3.00"), 300, 10, 0, 0);
        SrsScheduleResult result = engine.schedule(snapshot, ReviewRating.EASY, fixedClock);

        assertEquals(365, result.nextIntervalDays(), "Interval must not exceed 365 days");
        assertEquals(365 * 86400L, result.intervalDurationSeconds());
    }

    @ParameterizedTest
    @EnumSource(ReviewRating.class)
    @DisplayName("All ratings produce valid non-null outputs across all states")
    void allRatingsValid(ReviewRating rating) {
        for (CardLearningState state : CardLearningState.values()) {
            SrsSnapshot snapshot = new SrsSnapshot(state, new BigDecimal("2.50"), 1, (state == CardLearningState.REVIEW ? 1 : 0), 0, 0);
            SrsScheduleResult result = engine.schedule(snapshot, rating, fixedClock);

            assertNotNull(result);
            assertNotNull(result.nextState());
            assertNotNull(result.nextEaseFactor());
            assertTrue(result.nextIntervalDays() >= 0);
            assertTrue(result.intervalDurationSeconds() >= 600L);
            assertNotNull(result.dueAt());
            assertNotNull(result.humanIntervalLabel());
            assertEquals(rating.quality(), result.qualityScore());
            assertEquals("SM2-TOEIC-v1", result.algorithmVersion());
        }
    }
}
