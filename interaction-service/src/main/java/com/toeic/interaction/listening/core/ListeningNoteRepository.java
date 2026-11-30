package com.toeic.interaction.listening.core;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ListeningNoteRepository {
    List<ListeningNote> findByLesson(UUID userId, UUID lessonId);

    ListeningNote create(
            UUID userId,
            UUID lessonId,
            Integer positionMs,
            String body,
            Instant now,
            int maxPerLesson,
            int maxPerUser);

    ListeningNote update(
            UUID userId,
            UUID noteId,
            long expectedVersion,
            Integer positionMs,
            String body,
            Instant now);

    boolean delete(UUID userId, UUID noteId);
}
