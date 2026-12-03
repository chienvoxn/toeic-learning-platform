package com.toeic.content.provenance.core;

import java.util.Objects;

public class SourceApprovalMatcher {
    private final boolean allowSyntheticSources;

    public SourceApprovalMatcher() {
        this(false);
    }

    public SourceApprovalMatcher(boolean allowSyntheticSources) {
        this.allowSyntheticSources = allowSyntheticSources;
    }

    public SourceMatchResult match(SourceApprovalRegistry registry, PackageSourceDeclaration declaration) {
        if (registry == null || declaration == null
                || isBlank(declaration.sourceId()) || isBlank(declaration.revision())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_NOT_APPROVED,
                    "Source declaration is missing sourceId or revision"
            );
        }

        var maybeEntry = registry.find(declaration.sourceId(), declaration.revision());
        if (maybeEntry.isEmpty()) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_NOT_APPROVED,
                    "Source not found in approval registry: " + declaration.sourceId() + "@" + declaration.revision()
            );
        }

        SourceApprovalEntry entry = maybeEntry.get();

        if (entry.kind() == SourceKind.SYNTHETIC_TEST && !allowSyntheticSources) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_NOT_APPROVED,
                    "Synthetic source is not allowed when synthetic sources are disabled"
            );
        }

        if (declaration.resourceKind() == null
                || !entry.allowedResourceKinds().contains(declaration.resourceKind())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.RESOURCE_KIND_NOT_ALLOWED,
                    "Resource kind not allowed for source: " + declaration.resourceKind()
            );
        }

        if (declaration.licenseSpdx() != null
                && !Objects.equals(declaration.licenseSpdx(), entry.licenseSpdx())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_MISMATCH,
                    "Declared licenseSpdx does not match registry"
            );
        }

        if (declaration.kind() != null
                && declaration.kind() != entry.kind()) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_MISMATCH,
                    "Declared kind does not match registry"
            );
        }

        if (declaration.approvalRef() != null
                && !Objects.equals(declaration.approvalRef(), entry.approvalRef())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_MISMATCH,
                    "Declared approvalRef does not match registry"
            );
        }

        if (declaration.attributionRequired() != null
                && !Objects.equals(declaration.attributionRequired(), entry.attributionRequired())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_MISMATCH,
                    "Declared attributionRequired does not match registry"
            );
        }

        if (declaration.licenseTextSha256() != null
                && !entry.licenseTextSha256().equalsIgnoreCase(declaration.licenseTextSha256())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.SOURCE_MISMATCH,
                    "Declared licenseTextSha256 does not match registry"
            );
        }

        if (Boolean.TRUE.equals(declaration.thirdParty())) {
            return SourceMatchResult.rejected(
                    ProvenanceErrorCode.THIRD_PARTY_NOT_ALLOWED,
                    "Third-party content is rejected"
            );
        }

        return SourceMatchResult.approved(entry);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
