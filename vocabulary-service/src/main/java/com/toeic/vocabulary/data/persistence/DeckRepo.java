package com.toeic.vocabulary.data.persistence;

import static com.toeic.vocabulary.data.persistence.PublicLibraryQueries.*;

import com.toeic.vocabulary.core.Deck;
import com.toeic.vocabulary.core.DeckStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface DeckRepo extends JpaRepository<Deck, UUID> {
    @Query(value = "SELECT d.* FROM decks d WHERE d.deck_id = :id AND " + PUBLIC_LIBRARY_SPEC, nativeQuery = true)
    Optional<Deck> findPublic(UUID id);

    @Query(value = """
            SELECT d.* FROM decks d
            WHERE ((:includePublic AND """ + " " + PUBLIC_LIBRARY_SPEC + """
                ) OR (d.owner_id = :owner AND d.status IN ('ACTIVE', 'ARCHIVED')))
              AND (CAST(:category AS varchar) IS NULL OR upper(d.category) = :category)
            ORDER BY d.display_order, d.deck_id
            LIMIT :size OFFSET :offset
            """, nativeQuery = true)
    List<Deck> list(String category, UUID owner, boolean includePublic, long offset, int size);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Deck d WHERE d.deckId = :id")
    Optional<Deck> lockForUpdate(UUID id);

    @Query(value = """
            SELECT d.* FROM decks d JOIN flashcards f ON d.deck_id = f.deck_id
            WHERE f.card_id = :cardId AND """ + " " + STUDY_CARD + """

            FOR SHARE OF d, f
            """, nativeQuery = true)
    Optional<Deck> lockForStudy(UUID learnerId, UUID cardId);

    @Query(value = "SELECT " + HAS_PROGRESS + " FROM decks d WHERE d.deck_id = :deckId", nativeQuery = true)
    boolean hasProgress(UUID learnerId, UUID deckId);

    @Query("""
            SELECT d FROM Deck d WHERE d.ownerId = :owner AND d.status <> com.toeic.vocabulary.core.DeckStatus.REMOVED
            AND (cast(:status as String) IS NULL OR d.status = :status)
            AND (d.status <> com.toeic.vocabulary.core.DeckStatus.DELETED OR d.deletedAt >= :trashCutoff)
            ORDER BY d.displayOrder, d.deckId
            """)
    List<Deck> findMine(UUID owner, DeckStatus status, Instant trashCutoff);

    int countByOwnerIdAndStatusNot(UUID owner, DeckStatus status);
}
