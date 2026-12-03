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
        OffsetDateTime approvedAt
) {
    public SourceApprovalEntry {
        if (sourceId != null && sourceId.contains("@")) {
            throw new IllegalArgumentException("sourceId must not contain reserved character '@'");
        }
        if (revision != null && revision.contains("@")) {
            throw new IllegalArgumentException("revision must not contain reserved character '@'");
        }
    }

    public String compositeSourceId() {
        return sourceId + "@" + revision;
    }
}
