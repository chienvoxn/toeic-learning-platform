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
    public String compositeSourceId() {
        return sourceId + "@" + revision;
    }
}
