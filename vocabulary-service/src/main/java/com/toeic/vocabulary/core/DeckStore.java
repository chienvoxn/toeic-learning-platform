package com.toeic.vocabulary.core;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeckStore {
    List<Deck> findPublishedDecks(String category);
    Optional<Deck> findPublishedDeckById(UUID deckId);
    boolean isPublishedDeck(UUID deckId);
}
