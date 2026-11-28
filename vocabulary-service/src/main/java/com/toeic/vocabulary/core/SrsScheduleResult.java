package com.toeic.vocabulary.core;

import java.math.BigDecimal;
import java.time.Instant;

public record SrsScheduleResult(
        CardLearningState nextState,
        BigDecimal nextEaseFactor,
        int nextIntervalDays,
        long intervalDurationSeconds,
        int nextRepetitions,
        int nextLearningStep,
        int nextLapseCount,
        Instant dueAt,
        String humanIntervalLabel,
        int qualityScore,
        String algorithmVersion
) {}
