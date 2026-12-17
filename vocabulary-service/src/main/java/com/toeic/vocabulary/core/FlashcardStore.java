package com.toeic.vocabulary.core;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FlashcardStore {
    List<Flashcard> findByDeckIdOrderByPosition(UUID deckId);
    List<Flashcard> findAllByDeckIdOrderByPosition(UUID deckId);
    Optional<Flashcard> findById(UUID cardId);
    Optional<Flashcard> findByIdAndDeckId(UUID cardId, UUID deckId);
    Optional<Flashcard> lockForUpdate(UUID cardId, UUID deckId);
    Optional<Flashcard> findPublishedByHeadword(UUID learnerId, String word);
    List<Flashcard> findPublishedSavedCards(UUID learnerId);
    Optional<Flashcard> findPublishedById(UUID cardId);
    int countByDeckId(UUID deckId);
    int countActiveByOwnerId(UUID ownerId);
    int maxActivePosition(UUID deckId);
    boolean existsActiveAtPosition(UUID deckId, int position);
    Flashcard save(Flashcard card);
    void flush();
    int countTotalPublished();
}
