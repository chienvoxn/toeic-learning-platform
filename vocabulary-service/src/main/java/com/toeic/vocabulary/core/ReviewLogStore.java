package com.toeic.vocabulary.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReviewLogStore {
    Optional<ReviewLog> findByLearnerIdAndRequestId(UUID learnerId, UUID requestId);
    ReviewLog save(ReviewLog log);
    List<ReviewLog> findHistory(UUID learnerId, UUID deckId, int page, int size);
    long countHistory(UUID learnerId, UUID deckId);
    int countDistinctCardsReviewedToday(UUID learnerId, Instant startOfDayUtc, Instant endOfDayUtc);
    long countTotalReviews(UUID learnerId);
    long countPositiveRecallReviews(UUID learnerId);
}
