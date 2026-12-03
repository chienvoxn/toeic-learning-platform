package com.toeic.content.data.persistence;

import java.time.OffsetDateTime;
import java.util.UUID;

public record ContentProvenance(
        String resourceType,
        UUID resourceId,
        String sourceId,
        String sourceItemId,
        String contentHash,
        String licenseSpdx,
        String attribution,
        boolean thirdParty,
        String transforms,
        OffsetDateTime agentCheckAt,
        UUID reviewedBy,
        OffsetDateTime reviewedAt
) {}
