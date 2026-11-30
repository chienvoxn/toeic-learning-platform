package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.ReviewLog;
import com.toeic.vocabulary.core.ReviewLogStore;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class JpaReviewLogStore implements ReviewLogStore {

    private final ReviewLogRepo reviewLogRepo;

    public JpaReviewLogStore(ReviewLogRepo reviewLogRepo) {
        this.reviewLogRepo = reviewLogRepo;
    }

    @Override
    public Optional<ReviewLog> findByLearnerIdAndRequestId(UUID learnerId, UUID requestId) {
        return reviewLogRepo.findByLearnerIdAndRequestId(learnerId, requestId);
    }

    @Override
    public ReviewLog save(ReviewLog log) {
        return reviewLogRepo.save(log);
    }

    @Override
    public List<ReviewLog> findHistory(UUID learnerId, UUID deckId, int page, int size) {
        long calculatedOffset = (long) page * (long) size;
        int offset = calculatedOffset > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) calculatedOffset;
        return reviewLogRepo.findHistory(learnerId, deckId, offset, size);
    }

    @Override
    public long countHistory(UUID learnerId, UUID deckId) {
        return reviewLogRepo.countHistory(learnerId, deckId);
    }

    @Override
    public int countDistinctCardsReviewedToday(UUID learnerId, Instant startOfDayUtc, Instant endOfDayUtc) {
        return reviewLogRepo.countDistinctCardsReviewedToday(learnerId, startOfDayUtc, endOfDayUtc);
    }

    @Override
    public long countTotalReviews(UUID learnerId) {
        return reviewLogRepo.countTotalReviews(learnerId);
    }

    @Override
    public long countPositiveRecallReviews(UUID learnerId) {
        return reviewLogRepo.countPositiveRecallReviews(learnerId);
    }
}
