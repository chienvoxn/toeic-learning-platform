package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.UUID;

public record MediaRecord(UUID id, UUID owner, Status status, long declaredBytes, Long sizeBytes,
                          String sha256, String originalName, String storageKey, Boolean faststart,
                          String rejectReason, Instant createdAt, Instant updatedAt, Instant expiresAt,
                          Instant purgedAt) {
    public enum Status {
        RESERVED, UPLOADING, READY, REJECTED, EXPIRED, DELETED;

        public boolean charged() {
            return this == RESERVED || this == UPLOADING || this == READY;
        }
    }

    public long chargedBytes() {
        return sizeBytes == null ? declaredBytes : sizeBytes;
    }
}
