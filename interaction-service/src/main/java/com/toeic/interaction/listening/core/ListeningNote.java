package com.toeic.interaction.listening.core;

import java.time.Instant;
import java.util.UUID;

public record ListeningNote(
        UUID noteId,
        UUID lessonId,
        Integer positionMs,
        String body,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public static final int MAX_BODY_LENGTH = 2000;
    public static final int MAX_POSITION_MS = 43_200_000;
    public static final int MAX_NOTES_PER_LESSON = 200;
    public static final int MAX_NOTES_PER_USER = 2000;

    public static String validateAndTrimBody(String raw) {
        if (raw == null) {
            throw ListeningException.validationFailed("body", "Note body is required");
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_BODY_LENGTH) {
            throw ListeningException.validationFailed("body",
                    "Note body must be between 1 and 2000 characters after trimming");
        }
        return trimmed;
    }

    public static Integer validatePositionMs(Long positionMs) {
        if (positionMs == null) {
            return null;
        }
        if (positionMs < 0 || positionMs > MAX_POSITION_MS) {
            throw ListeningException.validationFailed("positionMs",
                    "positionMs must be between 0 and 43200000");
        }
        return positionMs.intValue();
    }
}
