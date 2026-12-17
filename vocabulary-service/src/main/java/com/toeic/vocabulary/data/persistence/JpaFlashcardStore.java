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
    public List<Flashcard> findAllByDeckIdOrderByPosition(UUID deckId) {
        return flashcardRepo.findByDeckIdOrderByPositionAsc(deckId);
    }

    @Override
    public Optional<Flashcard> findById(UUID cardId) {
        return flashcardRepo.findById(cardId);
    }

    @Override
    public Optional<Flashcard> findByIdAndDeckId(UUID cardId, UUID deckId) {
        return flashcardRepo.findByCardIdAndDeckId(cardId, deckId);
    }

    @Override
    public Optional<Flashcard> lockForUpdate(UUID cardId, UUID deckId) {
        return flashcardRepo.lockByCardIdAndDeckId(cardId, deckId);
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
    public int countActiveByOwnerId(UUID ownerId) {
        return flashcardRepo.countActiveByOwnerId(ownerId);
    }

    @Override
    public int maxActivePosition(UUID deckId) {
        return flashcardRepo.maxActivePosition(deckId);
    }

    @Override
    public boolean existsActiveAtPosition(UUID deckId, int position) {
        return flashcardRepo.existsByDeckIdAndPositionAndDeletedAtIsNull(deckId, position);
    }

    @Override
    public Flashcard save(Flashcard card) {
        return flashcardRepo.save(card);
    }

    @Override
    public void flush() {
        flashcardRepo.flush();
    }

    @Override
    public int countTotalPublished() {
        return flashcardRepo.countTotalPublished();
    }
}
