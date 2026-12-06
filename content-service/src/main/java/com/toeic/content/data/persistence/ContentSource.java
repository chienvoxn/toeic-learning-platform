package com.toeic.content.data.persistence;

import java.time.OffsetDateTime;

public record ContentSource(
        String sourceId,
        String name,
        String kind,
        String url,
        String revision,
        OffsetDateTime retrievedAt,
        String licenseSpdx,
        String licenseTextSha256,
        String attribution,
        String approvalRef,
        OffsetDateTime approvedAt,
        String attributionText,
        boolean metadataRecorded
) {
    public ContentSource(
            String sourceId, String name, String kind, String url, String revision, OffsetDateTime retrievedAt,
            String licenseSpdx, String licenseTextSha256, String attribution, String approvalRef,
            OffsetDateTime approvedAt
    ) {
        this(sourceId, name, kind, url, revision, retrievedAt, licenseSpdx, licenseTextSha256, attribution,
                approvalRef, approvedAt, null, false);
    }
}
