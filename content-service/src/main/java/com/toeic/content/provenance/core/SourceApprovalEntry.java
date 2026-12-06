package com.toeic.content.provenance.core;

import java.time.OffsetDateTime;
import java.util.Set;

public record SourceApprovalEntry(
        String sourceId,
        String revision,
        SourceKind kind,
        String licenseSpdx,
        String licenseTextSha256,
        boolean attributionRequired,
        Set<ResourceKind> allowedResourceKinds,
        ThirdPartyPolicy thirdPartyPolicy,
        String approvalRef,
        OffsetDateTime approvedAt,
        String name,
        String url,
        OffsetDateTime retrievedAt,
        String attributionText
) {
    public SourceApprovalEntry {
        if (sourceId != null && sourceId.contains("@")) {
            throw new IllegalArgumentException("sourceId must not contain reserved character '@'");
        }
        if (revision != null && revision.contains("@")) {
            throw new IllegalArgumentException("revision must not contain reserved character '@'");
        }
    }

    public SourceApprovalEntry(
            String sourceId, String revision, SourceKind kind, String licenseSpdx, String licenseTextSha256,
            boolean attributionRequired, Set<ResourceKind> allowedResourceKinds, ThirdPartyPolicy thirdPartyPolicy,
            String approvalRef, OffsetDateTime approvedAt
    ) {
        this(sourceId, revision, kind, licenseSpdx, licenseTextSha256, attributionRequired, allowedResourceKinds,
                thirdPartyPolicy, approvalRef, approvedAt, null, null, null, null);
    }

    public boolean hasCompleteMetadata() {
        return name != null && !name.isBlank() && url != null && !url.isBlank() && retrievedAt != null
                && (!attributionRequired || attributionText != null && !attributionText.isBlank());
    }

    public String compositeSourceId() {
        return sourceId + "@" + revision;
    }
}
