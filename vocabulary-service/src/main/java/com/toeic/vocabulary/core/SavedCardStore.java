package com.toeic.vocabulary.core;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface SavedCardStore {
    Optional<UUID> findDeckId(UUID learnerId);
    boolean isSaved(UUID learnerId, UUID cardId);
    int count(UUID learnerId);
    boolean lockPublishedSource(UUID cardId);
    UUID getOrCreateDeck(UUID learnerId);
    boolean insert(UUID learnerId, UUID cardId, Instant now);
}
