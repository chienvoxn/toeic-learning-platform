package com.toeic.content.provenance.core;

public record SourceMatchResult(
        boolean approved,
        ProvenanceErrorCode errorCode,
        String message,
        SourceApprovalEntry resolvedEntry
) {
    public static SourceMatchResult approved(SourceApprovalEntry entry) {
        return new SourceMatchResult(true, null, "OK", entry);
    }

    public static SourceMatchResult rejected(ProvenanceErrorCode errorCode, String message) {
        return new SourceMatchResult(false, errorCode, message, null);
    }
}
