package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Flashcard;
import com.toeic.vocabulary.core.FlashcardStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class JpaFlashcardStore implements FlashcardStore {

    private final FlashcardRepo flashcardRepo;

    public JpaFlashcardStore(FlashcardRepo flashcardRepo) {
        this.flashcardRepo = flashcardRepo;
    }

    @Override
    public List<Flashcard> findByDeckIdOrderByPosition(UUID deckId) {
        return flashcardRepo.findByDeckIdAndDeletedAtIsNullOrderByPositionAsc(deckId);
    }

    @Override
    public Optional<Flashcard> findById(UUID cardId) {
        return flashcardRepo.findById(cardId);
    }

    @Override
    public Optional<Flashcard> findPublishedByHeadword(UUID learnerId, String word) {
        return flashcardRepo.findPublishedByHeadword(learnerId, word);
    }

    @Override
    public List<Flashcard> findPublishedSavedCards(UUID learnerId) {
        return flashcardRepo.findPublishedSavedCards(learnerId);
    }

    @Override
    public Optional<Flashcard> findPublishedById(UUID cardId) {
        return flashcardRepo.findPublishedById(cardId);
    }

    @Override
    public int countByDeckId(UUID deckId) {
        return flashcardRepo.countByDeckIdAndDeletedAtIsNull(deckId);
    }

    @Override
    public int countTotalPublished() {
        return flashcardRepo.countTotalPublished();
    }
}
