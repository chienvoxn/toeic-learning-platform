package com.toeic.content.listening.core;

import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Tier;
import java.time.Duration;

public record MediaSettings(Limits learner, Limits teacher, long globalCapBytes, long minFreeBytes,
                            Duration reservationTtl, Duration playbackTtl, Duration uploadHeartbeat,
                            Duration uploadStale, int purgeMaxAttempts, int purgeBacklogBlock) {
    public MediaSettings {
        if (!valid(learner) || !valid(teacher) || globalCapBytes <= 0 || minFreeBytes < 0
                || reservationTtl.isNegative() || reservationTtl.isZero()
                || playbackTtl.isNegative() || playbackTtl.isZero()
                || uploadHeartbeat.isNegative() || uploadHeartbeat.isZero()
                || uploadStale.compareTo(uploadHeartbeat) <= 0
                || purgeMaxAttempts <= 0 || purgeBacklogBlock < 0) {
            throw new IllegalArgumentException("Invalid Listening limits or intervals");
        }
    }

    public Limits limits(Tier tier) {
        return tier == Tier.TEACHER ? teacher : learner;
    }

    private static boolean valid(Limits limits) {
        return limits.maxVideos() >= 0 && limits.maxFileBytes() > 0 && limits.maxTotalBytes() > 0;
    }
}
