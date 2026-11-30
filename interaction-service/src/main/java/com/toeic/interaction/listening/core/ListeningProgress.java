package com.toeic.interaction.listening.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

public record ListeningProgress(
        UUID lessonId,
        int lastPositionMs,
        int maxPositionMs,
        boolean completed,
        BigDecimal playbackRate,
        Instant updatedAt) {

    public static final int MAX_POSITION_MS = 43_200_000;
    public static final BigDecimal MIN_RATE = new BigDecimal("0.25");
    public static final BigDecimal MAX_RATE = new BigDecimal("4.00");
    public static final BigDecimal DEFAULT_RATE = new BigDecimal("1.00");
    private static final BigDecimal MAX_POSITION_DECIMAL = BigDecimal.valueOf(MAX_POSITION_MS);

    public static int clampPosition(BigDecimal raw) {
        if (raw == null || raw.compareTo(BigDecimal.ZERO) <= 0) {
            return 0;
        }
        if (raw.compareTo(MAX_POSITION_DECIMAL) >= 0) {
            return MAX_POSITION_MS;
        }
        return raw.intValue();
    }

    public static BigDecimal clampRate(BigDecimal raw) {
        if (raw == null) {
            return DEFAULT_RATE;
        }
        BigDecimal clamped = raw;
        if (clamped.compareTo(MIN_RATE) < 0) {
            clamped = MIN_RATE;
        } else if (clamped.compareTo(MAX_RATE) > 0) {
            clamped = MAX_RATE;
        }
        return clamped.setScale(2, RoundingMode.HALF_UP);
    }
}
