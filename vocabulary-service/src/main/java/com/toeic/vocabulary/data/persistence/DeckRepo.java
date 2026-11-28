package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Deck;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DeckRepo extends JpaRepository<Deck, UUID> {
    List<Deck> findByPublishedTrueOrderByDisplayOrderAsc();
    List<Deck> findByPublishedTrueAndCategoryIgnoreCaseOrderByDisplayOrderAsc(String category);
    Optional<Deck> findByDeckIdAndPublishedTrue(UUID deckId);
}
