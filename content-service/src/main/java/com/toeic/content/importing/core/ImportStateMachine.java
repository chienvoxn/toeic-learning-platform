package com.toeic.content.importing.core;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Valid state transitions for import jobs per EVO 11 §4.
 */
public final class ImportStateMachine {
    private static final Map<ImportJobState, Set<ImportJobState>> ALLOWED_TRANSITIONS;

    static {
        Map<ImportJobState, Set<ImportJobState>> map = new EnumMap<>(ImportJobState.class);
        map.put(ImportJobState.UPLOADING, EnumSet.of(
                ImportJobState.UPLOADED,
                ImportJobState.DUPLICATE,
                ImportJobState.FAILED,
                ImportJobState.EXPIRED));
        map.put(ImportJobState.UPLOADED, EnumSet.of(
                ImportJobState.VALIDATING,
                ImportJobState.FAILED,
                ImportJobState.EXPIRED));
        map.put(ImportJobState.VALIDATING, EnumSet.of(
                ImportJobState.VALIDATED,
                ImportJobState.REJECTED,
                ImportJobState.FAILED,
                ImportJobState.EXPIRED));
        map.put(ImportJobState.VALIDATED, EnumSet.of(
                ImportJobState.COMMITTING,
                ImportJobState.CANCELLED,
                ImportJobState.EXPIRED));
        map.put(ImportJobState.COMMITTING, EnumSet.of(
                ImportJobState.COMMITTED,
                ImportJobState.FAILED_COMMIT));
        map.put(ImportJobState.FAILED_COMMIT, EnumSet.of(
                ImportJobState.COMMITTING,
                ImportJobState.EXPIRED,
                ImportJobState.CANCELLED));
        ALLOWED_TRANSITIONS = Map.copyOf(map);
    }

    private ImportStateMachine() {}

    public static boolean isValidTransition(ImportJobState from, ImportJobState to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }
}
