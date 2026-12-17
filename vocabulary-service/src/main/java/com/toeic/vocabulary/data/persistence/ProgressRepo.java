package com.toeic.vocabulary.data.persistence;

import static com.toeic.vocabulary.data.persistence.PublicLibraryQueries.STUDY_CARD;

import com.toeic.vocabulary.core.LearnerCardProgress;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ProgressRepo extends JpaRepository<LearnerCardProgress, UUID> {

    Optional<LearnerCardProgress> findByLearnerIdAndCardId(UUID learnerId, UUID cardId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM LearnerCardProgress p WHERE p.learnerId = :learnerId AND p.cardId = :cardId")
    Optional<LearnerCardProgress> lockByLearnerAndCard(@Param("learnerId") UUID learnerId,
                                                      @Param("cardId") UUID cardId);

    @Modifying
    @Query(value = """
        INSERT INTO learner_card_progress (
            progress_id, learner_id, card_id, state, ease_factor, interval_days,
            repetitions, learning_step, due_at, last_reviewed_at, review_count, lapse_count, version
        ) VALUES (:progressId, :learnerId, :cardId, 'NEW', 2.50, 0, 0, 0, :now, :now, 0, 0, 0)
        ON CONFLICT (learner_id, card_id) DO NOTHING
        """, nativeQuery = true)
    void insertStubIfAbsent(@Param("progressId") UUID progressId,
                            @Param("learnerId") UUID learnerId,
                            @Param("cardId") UUID cardId,
                            @Param("now") Instant now);

    List<LearnerCardProgress> findByLearnerIdAndCardIdIn(UUID learnerId, Collection<UUID> cardIds);

    List<LearnerCardProgress> findByLearnerId(UUID learnerId);

    @Query(value = """
        SELECT p.* FROM learner_card_progress p
        JOIN flashcards f ON p.card_id = f.card_id
        JOIN decks d ON f.deck_id = d.deck_id
        WHERE p.learner_id = :learnerId
          AND """ + " " + STUDY_CARD + """

          AND (CAST(:deckId AS uuid) IS NULL OR f.deck_id = :deckId)
          AND p.due_at <= :now
        ORDER BY p.due_at ASC, p.card_id ASC
        LIMIT :limit
        """, nativeQuery = true)
    List<LearnerCardProgress> findDueProgress(@Param("learnerId") UUID learnerId,
                                             @Param("deckId") UUID deckId,
                                             @Param("now") Instant now,
                                             @Param("limit") int limit);

    @Query(value = """
        SELECT COUNT(p.progress_id) FROM learner_card_progress p
        JOIN flashcards f ON p.card_id = f.card_id
        JOIN decks d ON f.deck_id = d.deck_id
        WHERE p.learner_id = :learnerId
          AND """ + " " + STUDY_CARD + """

          AND (CAST(:deckId AS uuid) IS NULL OR f.deck_id = :deckId)
          AND p.due_at <= :now
        """, nativeQuery = true)
    int countDueCards(@Param("learnerId") UUID learnerId,
                      @Param("deckId") UUID deckId,
                      @Param("now") Instant now);
}
