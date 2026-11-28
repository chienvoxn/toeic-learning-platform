package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Flashcard;
import com.toeic.vocabulary.core.LearnerCardProgress;
import com.toeic.vocabulary.core.ProgressStore;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class JpaProgressStore implements ProgressStore {

    private final ProgressRepo progressRepo;
    private final FlashcardRepo flashcardRepo;

    public JpaProgressStore(ProgressRepo progressRepo, FlashcardRepo flashcardRepo) {
        this.progressRepo = progressRepo;
        this.flashcardRepo = flashcardRepo;
    }

    @Override
    public Optional<LearnerCardProgress> findByLearnerIdAndCardId(UUID learnerId, UUID cardId) {
        return progressRepo.findByLearnerIdAndCardId(learnerId, cardId);
    }

    @Override
    public Optional<LearnerCardProgress> lockByLearnerAndCard(UUID learnerId, UUID cardId) {
        return progressRepo.lockByLearnerAndCard(learnerId, cardId);
    }

    @Override
    public void insertStubIfAbsent(UUID progressId, UUID learnerId, UUID cardId, Instant now) {
        progressRepo.insertStubIfAbsent(progressId, learnerId, cardId, now);
    }

    @Override
    public LearnerCardProgress save(LearnerCardProgress progress) {
        return progressRepo.save(progress);
    }

    @Override
    public Map<UUID, LearnerCardProgress> findByLearnerIdAndCardIds(UUID learnerId, List<UUID> cardIds) {
        if (cardIds == null || cardIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return progressRepo.findByLearnerIdAndCardIdIn(learnerId, cardIds).stream()
                .collect(Collectors.toMap(LearnerCardProgress::getCardId, Function.identity(), (a, b) -> a));
    }

    @Override
    public List<LearnerCardProgress> findDueProgress(UUID learnerId, UUID deckId, Instant now, int limit) {
        return progressRepo.findDueProgress(learnerId, deckId, now, limit);
    }

    @Override
    public List<Flashcard> findNewFlashcards(UUID learnerId, UUID deckId, int limit) {
        return flashcardRepo.findNewFlashcards(learnerId, deckId, limit);
    }

    @Override
    public int countDueCards(UUID learnerId, UUID deckId, Instant now) {
        return progressRepo.countDueCards(learnerId, deckId, now);
    }

    @Override
    public int countNewCards(UUID learnerId, UUID deckId) {
        return flashcardRepo.countNewCards(learnerId, deckId);
    }

    public List<LearnerCardProgress> findAllForLearner(UUID learnerId) {
        return progressRepo.findByLearnerId(learnerId);
    }
}
