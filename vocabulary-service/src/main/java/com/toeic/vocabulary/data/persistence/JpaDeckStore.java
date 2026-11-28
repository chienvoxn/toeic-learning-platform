package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Deck;
import com.toeic.vocabulary.core.DeckStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class JpaDeckStore implements DeckStore {

    private final DeckRepo deckRepo;

    public JpaDeckStore(DeckRepo deckRepo) {
        this.deckRepo = deckRepo;
    }

    @Override
    public List<Deck> findPublishedDecks(String category) {
        if (category == null || category.isBlank() || "ALL".equalsIgnoreCase(category)) {
            return deckRepo.findByPublishedTrueOrderByDisplayOrderAsc();
        }
        return deckRepo.findByPublishedTrueAndCategoryIgnoreCaseOrderByDisplayOrderAsc(category.trim());
    }

    @Override
    public Optional<Deck> findPublishedDeckById(UUID deckId) {
        return deckRepo.findByDeckIdAndPublishedTrue(deckId);
    }

    @Override
    public boolean isPublishedDeck(UUID deckId) {
        return deckRepo.findByDeckIdAndPublishedTrue(deckId).isPresent();
    }
}
