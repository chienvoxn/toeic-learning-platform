package com.toeic.vocabulary.core;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ProgressStore {
    Optional<LearnerCardProgress> findByLearnerIdAndCardId(UUID learnerId, UUID cardId);
    Optional<LearnerCardProgress> lockByLearnerAndCard(UUID learnerId, UUID cardId);
    void insertStubIfAbsent(UUID progressId, UUID learnerId, UUID cardId, Instant now);
    LearnerCardProgress save(LearnerCardProgress progress);
    Map<UUID, LearnerCardProgress> findByLearnerIdAndCardIds(UUID learnerId, List<UUID> cardIds);
    List<LearnerCardProgress> findDueProgress(UUID learnerId, UUID deckId, Instant now, int limit);
    List<Flashcard> findNewFlashcards(UUID learnerId, UUID deckId, int limit);
    int countDueCards(UUID learnerId, UUID deckId, Instant now);
    int countNewCards(UUID learnerId, UUID deckId);
}
