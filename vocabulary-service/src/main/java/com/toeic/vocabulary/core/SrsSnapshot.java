package com.toeic.vocabulary.core;

import java.math.BigDecimal;

public record SrsSnapshot(
        CardLearningState state,
        BigDecimal easeFactor,
        int intervalDays,
        int repetitions,
        int learningStep,
        int lapseCount
) {
    public static SrsSnapshot initial() {
        return new SrsSnapshot(CardLearningState.NEW, new BigDecimal("2.50"), 0, 0, 0, 0);
    }
}
