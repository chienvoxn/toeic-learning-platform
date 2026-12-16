package com.toeic.vocabulary.core;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FlashcardStore {
    List<Flashcard> findByDeckIdOrderByPosition(UUID deckId);
    Optional<Flashcard> findById(UUID cardId);
    Optional<Flashcard> findPublishedByHeadword(UUID learnerId, String word);
    List<Flashcard> findPublishedSavedCards(UUID learnerId);
    Optional<Flashcard> findPublishedById(UUID cardId);
    int countByDeckId(UUID deckId);
    int countTotalPublished();
}
