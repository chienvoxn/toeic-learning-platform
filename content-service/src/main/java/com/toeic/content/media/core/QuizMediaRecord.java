package com.toeic.content.media.core;

import java.time.OffsetDateTime;
import java.util.UUID;

public record QuizMediaRecord(
        UUID mediaId,
        String fileName,
        UUID uploaderUserId,
        QuizMediaKind kind,
        String declaredMime,
        String verifiedMime,
        String sha256,
        Long sizeBytes,
        QuizMediaStatus status,
        boolean legacy,
        OffsetDateTime createdAt,
        OffsetDateTime verifiedAt
) {}
