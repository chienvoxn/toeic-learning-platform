package com.toeic.vocabulary.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeckStore {
    List<Deck> findPublishedDecks(String category);
    Optional<Deck> findPublishedDeckById(UUID deckId);
    boolean isPublishedDeck(UUID deckId);
    Optional<Deck> findById(UUID deckId);
    Optional<Deck> lockForUpdate(UUID deckId);
    Optional<Deck> lockForStudy(UUID learnerId, UUID cardId);
    boolean hasProgress(UUID learnerId, UUID deckId);
    List<Deck> list(String category, UUID owner, boolean includePublic, int page, int size);
    List<Deck> findMine(UUID owner, DeckStatus status, Instant trashCutoff);
    int countOwned(UUID owner);
    void create(Deck deck);
    void audit(Deck deck, UUID actorId, String role, String action,
               DeckStatus previousStatus, DeckVisibility previousVisibility, Instant now);
    void audit(Deck deck, UUID actorId, String role, String action,
               DeckStatus previousStatus, DeckVisibility previousVisibility,
               String reasonCode, String note, Instant now);
    List<Deck> findAdminDecks(String scope, DeckStatus status, String query, int page, int size);
    long countAdminDecks(String scope, DeckStatus status, String query);
    List<VocabularyViews.DeckAuditEntryView> findAuditEntries(UUID deckId);
}
