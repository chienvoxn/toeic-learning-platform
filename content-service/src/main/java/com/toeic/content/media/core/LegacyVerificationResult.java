package com.toeic.content.media.core;

import java.util.List;

/**
 * Result of a bounded M1 legacy media verification run.
 */
public record LegacyVerificationResult(
        boolean skippedBecauseLocked,
        boolean hasMore,
        int processedCount,
        int markedReadyCount,
        int linksCreatedCount,
        int markedQuarantinedCount,
        int promotedFromQuarantinedCount,
        int unchangedCount,
        int externalUrlCount,
        int unsafeReferenceCount,
        int unsafeDiskEntryCount,
        int skippedNonLegacyCount,
        int pendingRemainingCount,
        long durationMillis,
        List<Transition> transitions
) {
    public record Transition(
            String fileName,
            QuizMediaStatus fromStatus,
            QuizMediaStatus toStatus,
            String reasonCode
    ) {}

    public LegacyVerificationResult {
        transitions = transitions == null ? List.of() : List.copyOf(transitions);
    }

    public static LegacyVerificationResult skippedLocked() {
        return new LegacyVerificationResult(
                true, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0L, List.of());
    }
}
