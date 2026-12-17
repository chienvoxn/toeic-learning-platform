package com.toeic.vocabulary.data.persistence;

import static com.toeic.vocabulary.data.persistence.PublicLibraryQueries.*;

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
    List<Flashcard> findByDeckIdAndDeletedAtIsNullOrderByPositionAsc(UUID deckId);
    List<Flashcard> findByDeckIdOrderByPositionAsc(UUID deckId);
    Optional<Flashcard> findByCardIdAndDeckId(UUID cardId, UUID deckId);

    @Query("SELECT f FROM Flashcard f WHERE f.cardId = :cardId AND f.deckId = :deckId")
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<Flashcard> lockByCardIdAndDeckId(@Param("cardId") UUID cardId, @Param("deckId") UUID deckId);

    int countByDeckIdAndDeletedAtIsNull(UUID deckId);
    boolean existsByDeckIdAndPositionAndDeletedAtIsNull(UUID deckId, int position);

    @Query(value = "SELECT COALESCE(MAX(f.position), 0) FROM flashcards f WHERE f.deck_id = :deckId AND f.deleted_at IS NULL", nativeQuery = true)
    int maxActivePosition(@Param("deckId") UUID deckId);

    @Query(value = "SELECT COUNT(*) FROM flashcards f JOIN decks d ON d.deck_id = f.deck_id WHERE d.owner_id = :ownerId AND f.deleted_at IS NULL", nativeQuery = true)
    int countActiveByOwnerId(@Param("ownerId") UUID ownerId);

    @Query(value = """
            SELECT f.* FROM flashcards f
            JOIN decks d ON d.deck_id = f.deck_id
            LEFT JOIN learner_saved_cards s ON s.card_id = f.card_id AND s.learner_id = :learnerId
            WHERE """ + " " + PUBLIC_CARD + """

             AND lower(f.english_word) = :word
            ORDER BY (s.card_id IS NULL), d.display_order, d.deck_id, f.position, f.card_id
            LIMIT 1
            """, nativeQuery = true)
    Optional<Flashcard> findPublishedByHeadword(@Param("learnerId") UUID learnerId, @Param("word") String word);

    @Query(value = """
            SELECT f.* FROM learner_saved_cards s
            JOIN flashcards f ON f.card_id = s.card_id
            JOIN decks d ON d.deck_id = f.deck_id
            WHERE s.learner_id = :learnerId AND """ + " " + PUBLIC_CARD + """

            ORDER BY s.saved_at, f.card_id
            """, nativeQuery = true)
    List<Flashcard> findPublishedSavedCards(@Param("learnerId") UUID learnerId);

    @Query(value = "SELECT f.* FROM flashcards f JOIN decks d ON d.deck_id = f.deck_id WHERE " + PUBLIC_CARD + " AND f.card_id = :cardId", nativeQuery = true)
    Optional<Flashcard> findPublishedById(@Param("cardId") UUID cardId);

    @Query(value = "SELECT COUNT(*) FROM flashcards f JOIN decks d ON d.deck_id = f.deck_id WHERE " + PUBLIC_CARD, nativeQuery = true)
    int countTotalPublished();

    @Query(value = """
        SELECT f.* FROM flashcards f
        JOIN decks d ON f.deck_id = d.deck_id
        LEFT JOIN learner_card_progress p ON f.card_id = p.card_id AND p.learner_id = :learnerId
        WHERE """ + " " + STUDY_CARD + """

          AND (CAST(:deckId AS uuid) IS NULL OR f.deck_id = :deckId)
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
        WHERE """ + " " + STUDY_CARD + """

          AND (CAST(:deckId AS uuid) IS NULL OR f.deck_id = :deckId)
          AND p.card_id IS NULL
        """, nativeQuery = true)
    int countNewCards(@Param("learnerId") UUID learnerId,
                      @Param("deckId") UUID deckId);
}
