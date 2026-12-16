package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Flashcard;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface FlashcardRepo extends JpaRepository<Flashcard, UUID> {
    List<Flashcard> findByDeckIdOrderByPositionAsc(UUID deckId);
    int countByDeckId(UUID deckId);

    @Query(value = """
            SELECT f.* FROM flashcards f
            JOIN decks d ON d.deck_id = f.deck_id
            WHERE d.published = true AND lower(f.english_word) = :word
            ORDER BY d.display_order, d.deck_id, f.position, f.card_id
            LIMIT 1
            """, nativeQuery = true)
    Optional<Flashcard> findPublishedByHeadword(@Param("word") String word);

    @Query("SELECT COUNT(f) FROM Flashcard f JOIN Deck d ON f.deckId = d.deckId WHERE d.published = true")
    int countTotalPublished();

    @Query(value = """
        SELECT f.* FROM flashcards f
        JOIN decks d ON f.deck_id = d.deck_id
        LEFT JOIN learner_card_progress p ON f.card_id = p.card_id AND p.learner_id = :learnerId
        WHERE d.published = true
          AND (:deckId IS NULL OR f.deck_id = :deckId)
          AND p.card_id IS NULL
        ORDER BY d.display_order ASC, f.position ASC, f.card_id ASC
        LIMIT :limit
        """, nativeQuery = true)
    List<Flashcard> findNewFlashcards(@Param("learnerId") UUID learnerId,
                                      @Param("deckId") UUID deckId,
                                      @Param("limit") int limit);

    @Query(value = """
        SELECT COUNT(f.card_id) FROM flashcards f
        JOIN decks d ON f.deck_id = d.deck_id
        LEFT JOIN learner_card_progress p ON f.card_id = p.card_id AND p.learner_id = :learnerId
        WHERE d.published = true
          AND (:deckId IS NULL OR f.deck_id = :deckId)
          AND p.card_id IS NULL
        """, nativeQuery = true)
    int countNewCards(@Param("learnerId") UUID learnerId,
                      @Param("deckId") UUID deckId);
}
