package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.ReviewLog;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ReviewLogRepo extends JpaRepository<ReviewLog, UUID> {

    String HISTORY_FILTER = """
        WHERE r.learner_id = :learnerId
          AND (CAST(:deckId AS uuid) IS NULL OR r.deck_id = :deckId OR EXISTS (
              SELECT 1 FROM learner_saved_decks d
              JOIN learner_saved_cards s ON s.learner_id = d.learner_id
              WHERE d.learner_id = :learnerId AND d.deck_id = :deckId AND s.card_id = r.card_id
          ))
        """;

    Optional<ReviewLog> findByLearnerIdAndRequestId(UUID learnerId, UUID requestId);

    @Query(value = """
        SELECT r.* FROM review_logs r
        """ + HISTORY_FILTER + """
        ORDER BY r.reviewed_at DESC, r.review_id DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<ReviewLog> findHistory(@Param("learnerId") UUID learnerId,
                                @Param("deckId") UUID deckId,
                                @Param("offset") int offset,
                                @Param("limit") int limit);

    @Query(value = "SELECT COUNT(*) FROM review_logs r " + HISTORY_FILTER, nativeQuery = true)
    long countHistory(@Param("learnerId") UUID learnerId, @Param("deckId") UUID deckId);

    @Query(value = """
        SELECT COUNT(DISTINCT r.card_id) FROM review_logs r
        WHERE r.learner_id = :learnerId
          AND r.reviewed_at >= :startUtc
          AND r.reviewed_at < :endUtc
        """, nativeQuery = true)
    int countDistinctCardsReviewedToday(@Param("learnerId") UUID learnerId,
                                        @Param("startUtc") Instant startUtc,
                                        @Param("endUtc") Instant endUtc);

    @Query("SELECT COUNT(r) FROM ReviewLog r WHERE r.learnerId = :learnerId")
    long countTotalReviews(@Param("learnerId") UUID learnerId);

    @Query("SELECT COUNT(r) FROM ReviewLog r WHERE r.learnerId = :learnerId AND r.rating IN ('HARD', 'GOOD', 'EASY')")
    long countPositiveRecallReviews(@Param("learnerId") UUID learnerId);
}
