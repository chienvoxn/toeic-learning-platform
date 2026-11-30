package com.toeic.interaction.listening.core;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ListeningProgressRepository {
    ListeningProgress upsert(
            UUID userId,
            UUID lessonId,
            int lastPositionMs,
            int maxPositionMs,
            boolean completed,
            BigDecimal playbackRate,
            Instant now);

    Optional<ListeningProgress> find(UUID userId, UUID lessonId);

    PageResult<ListeningProgress> findByUser(UUID userId, int page, int size);
}
