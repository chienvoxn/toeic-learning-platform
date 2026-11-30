package com.toeic.content.listening.core;

import java.util.Map;
import java.util.Set;

public record MediaQuota(Tier tier, Limits limits, Usage usage) {
    public enum Tier {
        LEARNER, TEACHER;

        public static Tier forRoles(Set<String> roles) {
            return roles.contains("TEACHER") || roles.contains("ADMIN") ? TEACHER : LEARNER;
        }
    }

    public record Limits(int maxVideos, long maxFileBytes, long maxTotalBytes) {}
    public record Usage(int videoCount, long usedBytes) {}
    public record Account(Usage usage, Integer maxVideos, Long maxFileBytes, Long maxTotalBytes) {
        public static final Account EMPTY = new Account(new Usage(0, 0), null, null, null);

        public Limits apply(Limits defaults) {
            return new Limits(maxVideos == null ? defaults.maxVideos() : maxVideos,
                    maxFileBytes == null ? defaults.maxFileBytes() : maxFileBytes,
                    maxTotalBytes == null ? defaults.maxTotalBytes() : maxTotalBytes);
        }
    }

    public void check(long declared) {
        if (declared > limits.maxFileBytes()) {
            throw new ListeningException(413, "FILE_TOO_LARGE", "File exceeds the upload size limit");
        }
        if (usage.videoCount() >= limits.maxVideos()) {
            throw exceeded("VIDEO_COUNT");
        }
        if (declared > limits.maxTotalBytes() - usage.usedBytes()) {
            throw exceeded("TOTAL_BYTES");
        }
    }

    public MediaQuota charge(long declared) {
        return new MediaQuota(tier, limits, new Usage(usage.videoCount() + 1, usage.usedBytes() + declared));
    }

    private static ListeningException exceeded(String limit) {
        return new ListeningException(409, "QUOTA_EXCEEDED", "Media quota exceeded", Map.of("limit", limit));
    }
}
