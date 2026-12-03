package com.toeic.content.importing.data;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ImportJobRecord(
        UUID importId,
        ImportKind kind,
        UUID ownerUserId,
        ImportJobState state,
        String packageSha256,
        Long packageBytes,
        String schemaVersion,
        String reportJson,
        long fenceToken,
        OffsetDateTime leaseExpiresAt,
        UUID duplicateOf,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime expiresAt,
        long version
) {}
