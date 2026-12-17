package com.toeic.vocabulary.core;

import com.toeic.vocabulary.core.DeckAccessPolicy.Action;
import com.toeic.vocabulary.core.DeckAccessPolicy.Actor;
import com.toeic.vocabulary.core.VocabularyViews.CardInput;
import com.toeic.vocabulary.core.VocabularyViews.FlashcardDetailView;
import com.toeic.vocabulary.core.VocabularyViews.ReorderCardsRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CardManagementService {
    private static final int MAX_CARDS_PER_DECK = 1000;
    private static final int MAX_CARDS_PER_USER = 10000;
    private static final int REORDER_OFFSET = 1_000_000;
    private static final Pattern VERSION = Pattern.compile("[0-9]+|\"[0-9]+\"");
    private static final Pattern UNSAFE_TEXT = Pattern.compile("[\\p{Cc}<>]");

    private final DeckStore decks;
    private final FlashcardStore cards;
    private final AdvisoryLockManager locks;
    private final Clock clock;
    private final DeckAccessPolicy access = new DeckAccessPolicy();

    public CardManagementService(DeckStore decks, FlashcardStore cards, AdvisoryLockManager locks, Clock clock) {
        this.decks = decks;
        this.cards = cards;
        this.locks = locks;
        this.clock = clock;
    }

    public record CardResult(FlashcardDetailView card, int contentVersion) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CardResult createCard(Actor actor, UUID deckId, CardInput input) {
        Instant now = clock.instant();
        Deck deck = lockDeckForEdit(actor, deckId, now);
        CardInput sanitized = validateAndSanitize(input, true);
        checkCardQuota(deck);

        int position;
        if (sanitized.position() == null) {
            position = cards.maxActivePosition(deckId) + 1;
        } else {
            position = sanitized.position();
            if (position < 1 || position > MAX_CARDS_PER_DECK) {
                throw bad("VALIDATION_ERROR", "Card position must be between 1 and " + MAX_CARDS_PER_DECK);
            }
            if (cards.existsActiveAtPosition(deckId, position)) {
                throw conflict("POSITION_CONFLICT", "Card position already exists: " + position);
            }
        }

        Flashcard card = Flashcard.create(
                deckId,
                position,
                sanitized.englishWord(),
                sanitized.ipa(),
                sanitized.partOfSpeech(),
                sanitized.vietnameseMeaning(),
                sanitized.exampleSentenceEn(),
                sanitized.exampleSentenceVi(),
                sanitized.toeicTip(),
                now
        );
        cards.save(card);
        cards.flush();
        deck.touchContent(now);
        return new CardResult(toView(card), card.getContentVersion());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CardResult editCard(Actor actor, UUID deckId, UUID cardId, String match, CardInput input) {
        Instant now = clock.instant();
        Deck deck = lockDeckForEdit(actor, deckId, now);
        Flashcard card = cards.lockForUpdate(cardId, deckId)
                .filter(c -> c.getDeletedAt() == null)
                .orElseThrow(() -> new CardNotFoundException("Card not found: " + cardId));

        if (match == null) {
            throw new DeckOperationException(428, "IF_MATCH_REQUIRED", "If-Match is required");
        }
        if (!VERSION.matcher(match).matches()) {
            throw bad("VALIDATION_ERROR", "Invalid If-Match version");
        }
        int expected;
        try {
            expected = Integer.parseInt(match.replace("\"", ""));
        } catch (NumberFormatException ex) {
            throw bad("VALIDATION_ERROR", "Invalid If-Match version");
        }
        if (expected != card.getContentVersion()) {
            throw new StaleVersionException("Card content version has changed");
        }

        CardInput sanitized = validateAndSanitize(input, false);
        if (sanitized.position() != null && sanitized.position() != card.getPosition()) {
            if (sanitized.position() < 1 || sanitized.position() > MAX_CARDS_PER_DECK) {
                throw bad("VALIDATION_ERROR", "Card position must be between 1 and " + MAX_CARDS_PER_DECK);
            }
            if (cards.existsActiveAtPosition(deckId, sanitized.position())) {
                throw conflict("POSITION_CONFLICT", "Card position already exists: " + sanitized.position());
            }
        }

        card.update(
                sanitized.englishWord(),
                sanitized.ipa(),
                sanitized.partOfSpeech(),
                sanitized.vietnameseMeaning(),
                sanitized.exampleSentenceEn(),
                sanitized.exampleSentenceVi(),
                sanitized.toeicTip(),
                sanitized.position(),
                now
        );
        cards.flush();
        deck.touchContent(now);
        return new CardResult(toView(card), card.getContentVersion());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteCard(Actor actor, UUID deckId, UUID cardId) {
        Instant now = clock.instant();
        Deck deck = lockDeckForEdit(actor, deckId, now);
        Flashcard card = cards.lockForUpdate(cardId, deckId)
                .filter(c -> c.getDeletedAt() == null)
                .orElseThrow(() -> new CardNotFoundException("Card not found: " + cardId));
        card.softDelete(now);
        cards.flush();
        deck.touchContent(now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CardResult restoreCard(Actor actor, UUID deckId, UUID cardId) {
        Instant now = clock.instant();
        Deck deck = lockDeckForEdit(actor, deckId, now);
        Flashcard card = cards.lockForUpdate(cardId, deckId)
                .orElseThrow(() -> new CardNotFoundException("Card not found: " + cardId));
        if (card.getDeletedAt() == null) {
            throw conflict("INVALID_STATE_TRANSITION", "Card is not deleted");
        }
        checkCardQuota(deck);

        int targetPos = card.getPosition();
        if (cards.existsActiveAtPosition(deckId, targetPos)) {
            targetPos = cards.maxActivePosition(deckId) + 1;
        }
        card.restore(targetPos, now);
        cards.flush();
        deck.touchContent(now);
        return new CardResult(toView(card), card.getContentVersion());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<FlashcardDetailView> reorderCards(Actor actor, UUID deckId, ReorderCardsRequest request) {
        Instant now = clock.instant();
        Deck deck = lockDeckForEdit(actor, deckId, now);
        if (request == null || request.orderedCardIds() == null) {
            throw bad("VALIDATION_ERROR", "orderedCardIds is required");
        }
        List<Flashcard> activeCards = cards.findByDeckIdOrderByPosition(deckId);
        List<UUID> orderedIds = request.orderedCardIds();
        if (orderedIds.size() != activeCards.size()) {
            throw bad("VALIDATION_ERROR", "orderedCardIds must match all active cards in the deck");
        }
        Set<UUID> seen = new HashSet<>();
        Map<UUID, Flashcard> byId = new HashMap<>(activeCards.size());
        for (Flashcard card : activeCards) {
            byId.put(card.getCardId(), card);
        }
        for (UUID id : orderedIds) {
            if (id == null || !seen.add(id) || !byId.containsKey(id)) {
                throw bad("VALIDATION_ERROR", "orderedCardIds must contain unique active card IDs");
            }
        }

        for (Flashcard card : activeCards) {
            card.moveToPosition(card.getPosition() + REORDER_OFFSET, now);
        }
        cards.flush();

        List<FlashcardDetailView> result = new ArrayList<>(orderedIds.size());
        for (int i = 0; i < orderedIds.size(); i++) {
            Flashcard card = byId.get(orderedIds.get(i));
            card.moveToPosition(i + 1, now);
            result.add(toView(card));
        }
        cards.flush();
        deck.touchContent(now);
        return result;
    }

    private Deck lockDeckForEdit(Actor actor, UUID deckId, Instant now) {
        Deck deck = decks.lockForUpdate(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        access.check(new DeckAccessPolicy.Access(actor, now, false), deck, Action.EDIT);
        return deck;
    }

    private void checkCardQuota(Deck deck) {
        if (deck.getOwnerId() != null) {
            locks.acquireTransactionAdvisoryLock("card-owner:" + deck.getOwnerId());
        }
        int deckCount = cards.countByDeckId(deck.getDeckId());
        if (deckCount >= MAX_CARDS_PER_DECK) {
            throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Deck card quota exceeded",
                    Map.of("limit", MAX_CARDS_PER_DECK, "current", deckCount));
        }
        if (deck.getOwnerId() != null) {
            int ownerCount = cards.countActiveByOwnerId(deck.getOwnerId());
            if (ownerCount >= MAX_CARDS_PER_USER) {
                throw new DeckOperationException(409, "QUOTA_EXCEEDED", "User card quota exceeded",
                        Map.of("limit", MAX_CARDS_PER_USER, "current", ownerCount));
            }
        }
    }

    private static CardInput validateAndSanitize(CardInput input, boolean create) {
        if (input == null) {
            throw bad("VALIDATION_ERROR", "Card payload is required");
        }
        String englishWord = sanitizeText(input.englishWord(), 120, create || input.englishWord() != null);
        String ipa = sanitizeText(input.ipa(), 120, false);
        String partOfSpeech = sanitizeText(input.partOfSpeech(), 32, false);
        String vietnameseMeaning = sanitizeText(input.vietnameseMeaning(), 300, false);
        String exampleEn = sanitizeText(input.exampleSentenceEn(), 500, false);
        String exampleVi = sanitizeText(input.exampleSentenceVi(), 500, false);
        String toeicTip = sanitizeText(input.toeicTip(), 400, false);

        if (create) {
            ipa = ipa == null ? "" : ipa;
            partOfSpeech = partOfSpeech == null ? "" : partOfSpeech;
            vietnameseMeaning = vietnameseMeaning == null ? "" : vietnameseMeaning;
            exampleEn = exampleEn == null ? "" : exampleEn;
            exampleVi = exampleVi == null ? "" : exampleVi;
        }
        return new CardInput(englishWord, ipa, partOfSpeech, vietnameseMeaning, exampleEn, exampleVi, toeicTip, input.position());
    }

    private static String sanitizeText(String raw, int maxCodePoints, boolean required) {
        if (raw == null) {
            if (required) {
                throw bad("VALIDATION_ERROR", "Required card field is missing");
            }
            return null;
        }
        String trimmed = raw.trim();
        if (required && trimmed.isEmpty()) {
            throw bad("VALIDATION_ERROR", "Required card field is blank");
        }
        if (trimmed.codePointCount(0, trimmed.length()) > maxCodePoints || UNSAFE_TEXT.matcher(trimmed).find()) {
            throw bad("VALIDATION_ERROR", "Invalid card text");
        }
        return trimmed;
    }

    private static FlashcardDetailView toView(Flashcard card) {
        return new FlashcardDetailView(
                card.getCardId(),
                card.getPosition(),
                card.getEnglishWord(),
                card.getIpa(),
                card.getPartOfSpeech(),
                card.getVietnameseMeaning(),
                card.getExampleSentenceEn(),
                card.getExampleSentenceVi(),
                card.getToeicTip(),
                CardLearningState.NEW,
                0,
                0,
                new BigDecimal("2.50"),
                null,
                false,
                0L,
                card.getContentVersion(),
                card.getDeletedAt()
        );
    }

    private static DeckOperationException bad(String code, String message) {
        return new DeckOperationException(400, code, message);
    }

    private static DeckOperationException conflict(String code, String message) {
        return new DeckOperationException(409, code, message);
    }
}
