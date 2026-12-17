package com.toeic.vocabulary.core;

import com.toeic.vocabulary.core.DeckAccessPolicy.Actor;
import com.toeic.vocabulary.core.VocabularyViews.AdminDeckPageView;
import com.toeic.vocabulary.core.VocabularyViews.AdminDeckSummaryView;
import com.toeic.vocabulary.core.VocabularyViews.AdminOwnerSummary;
import com.toeic.vocabulary.core.VocabularyViews.AdminRemoveDeckRequest;
import com.toeic.vocabulary.core.VocabularyViews.AdminRestoreDeckRequest;
import com.toeic.vocabulary.core.VocabularyViews.AdminUserUsageView;
import com.toeic.vocabulary.core.VocabularyViews.DeckAuditEntryView;
import com.toeic.vocabulary.core.VocabularyViews.DeckDetailView;
import com.toeic.vocabulary.core.VocabularyViews.DeckSummaryView;
import com.toeic.vocabulary.core.VocabularyViews.FlashcardDetailView;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminModerationService {
    private static final Set<String> VALID_REASON_CODES = Set.of(
            "COPYRIGHT", "INAPPROPRIATE", "SPAM", "INACCURATE", "OTHER"
    );

    private final DeckStore deckStore;
    private final FlashcardStore flashcardStore;
    private final Clock clock;

    public AdminModerationService(DeckStore deckStore, FlashcardStore flashcardStore, Clock clock) {
        this.deckStore = deckStore;
        this.flashcardStore = flashcardStore;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AdminDeckPageView listDecks(Actor actor, String scope, String statusStr, String query, int page, int size) {
        requireAdmin(actor);
        if (page < 0 || size < 1 || size > 100) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "page must be >= 0 and size between 1 and 100");
        }
        String normalizedScope = (scope == null || scope.isBlank()) ? "PUBLIC" : scope.strip().toUpperCase(Locale.ROOT);
        if (!normalizedScope.equals("PUBLIC") && !normalizedScope.equals("SYSTEM")) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "scope must be PUBLIC or SYSTEM");
        }
        DeckStatus status = parseStatus(statusStr);
        List<Deck> decks = deckStore.findAdminDecks(normalizedScope, status, query, page, size);
        long total = deckStore.countAdminDecks(normalizedScope, status, query);
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
        List<AdminDeckSummaryView> items = decks.stream().map(this::toSummary).toList();
        return new AdminDeckPageView(items, page, size, total, totalPages);
    }

    @Transactional(readOnly = true)
    public DeckDetailView getDeckDetail(Actor actor, UUID deckId) {
        requireAdmin(actor);
        Deck deck = deckStore.findById(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        requireModeratable(deck);
        List<FlashcardDetailView> cards = flashcardStore.findByDeckIdOrderByPosition(deckId).stream()
                .map(c -> new FlashcardDetailView(
                        c.getCardId(), c.getPosition(), c.getEnglishWord(), c.getIpa(),
                        c.getPartOfSpeech(), c.getVietnameseMeaning(), c.getExampleSentenceEn(),
                        c.getExampleSentenceVi(), c.getToeicTip(), CardLearningState.NEW,
                        0, 0, java.math.BigDecimal.valueOf(2.50), null, false,
                        null, c.getContentVersion(), c.getDeletedAt()))
                .toList();
        DeckSummaryView summary = new DeckSummaryView(
                deck.getDeckId(), deck.getSlug(), deck.getTitle(), deck.getDescription(),
                deck.getCategory(), deck.getCefrLevel(), cards.size(),
                cards.size(), 0, 0, 0, 0, 0, cards.size(),
                deck.getStatus() == DeckStatus.ACTIVE && deck.getVisibility() == DeckVisibility.PUBLIC,
                deck.getOwnerId() == null ? "SYSTEM" : "USER",
                false, deck.getVisibility(), deck.getStatus(), deck.getVersion(),
                deck.getLicense(), deck.getAuthorAttribution(), deck.getCopiedFromDeckId(),
                deck.getRemovedReasonCode());
        return new DeckDetailView(summary, cards);
    }

    @Transactional
    public AdminDeckSummaryView removeDeck(Actor actor, UUID deckId, long expectedVersion, AdminRemoveDeckRequest request) {
        requireAdmin(actor);
        if (request == null || request.reasonCode() == null || request.reasonCode().isBlank()) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "reasonCode is required");
        }
        String reasonCode = request.reasonCode().strip().toUpperCase(Locale.ROOT);
        if (!VALID_REASON_CODES.contains(reasonCode)) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "Invalid reasonCode");
        }
        String note = sanitizeNote(request.note());
        if (note == null || note.isBlank()) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "note is required");
        }

        Deck deck = deckStore.lockForUpdate(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        requireModeratable(deck);
        if (deck.getVersion() != expectedVersion) {
            throw new StaleVersionException("Deck version mismatch");
        }
        if (deck.getStatus() != DeckStatus.ACTIVE && deck.getStatus() != DeckStatus.ARCHIVED) {
            throw new DeckOperationException(409, "INVALID_STATE_TRANSITION", "Only ACTIVE or ARCHIVED decks can be removed");
        }

        Instant now = clock.instant();
        DeckStatus prevStatus = deck.getStatus();
        DeckVisibility prevVisibility = deck.getVisibility();
        deck.adminRemove(actor.userId(), reasonCode, note, now);
        deckStore.audit(deck, actor.userId(), "ADMIN", "ADMIN_REMOVE", prevStatus, prevVisibility, reasonCode, note, now);
        return toSummary(deck);
    }

    @Transactional
    public AdminDeckSummaryView restoreDeck(Actor actor, UUID deckId, long expectedVersion, AdminRestoreDeckRequest request) {
        requireAdmin(actor);
        if (request == null || request.restoreAs() == null || request.restoreAs().isBlank()) {
            throw new DeckOperationException(400, "RESTORE_AS_REQUIRED", "restoreAs is required");
        }
        DeckVisibility restoreAs;
        try {
            restoreAs = DeckVisibility.valueOf(request.restoreAs().strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "restoreAs must be PUBLIC or PRIVATE");
        }

        Deck deck = deckStore.lockForUpdate(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        requireModeratable(deck);
        if (deck.getVersion() != expectedVersion) {
            throw new StaleVersionException("Deck version mismatch");
        }
        if (deck.getStatus() != DeckStatus.REMOVED) {
            throw new DeckOperationException(409, "INVALID_STATE_TRANSITION", "Only REMOVED decks can be restored by admin");
        }
        if (deck.getOwnerId() == null && restoreAs != DeckVisibility.PUBLIC) {
            throw new DeckOperationException(409, "INVALID_STATE_TRANSITION", "System deck can only be restored as PUBLIC");
        }

        String note = sanitizeNote(request.note());
        Instant now = clock.instant();
        DeckStatus prevStatus = deck.getStatus();
        DeckVisibility prevVisibility = deck.getVisibility();
        deck.adminRestore(restoreAs, now);
        deckStore.audit(deck, actor.userId(), "ADMIN", "ADMIN_RESTORE", prevStatus, prevVisibility, null, note, now);
        return toSummary(deck);
    }

    @Transactional(readOnly = true)
    public List<DeckAuditEntryView> getAudit(Actor actor, UUID deckId) {
        requireAdmin(actor);
        Deck deck = deckStore.findById(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        requireModeratable(deck);
        return deckStore.findAuditEntries(deckId);
    }

    @Transactional(readOnly = true)
    public AdminUserUsageView getUsage(Actor actor, UUID userId) {
        requireAdmin(actor);
        if (userId == null) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "userId is required");
        }
        long activeDecks = deckStore.countOwned(userId);
        long totalCards = flashcardStore.countActiveByOwnerId(userId);
        return new AdminUserUsageView(userId, activeDecks, totalCards);
    }

    private static void requireAdmin(Actor actor) {
        if (!actor.hasRole("ADMIN")) {
            throw new DeckOperationException(403, "FORBIDDEN", "Admin role required");
        }
    }

    private static void requireModeratable(Deck deck) {
        if (deck.getVisibility() != DeckVisibility.PUBLIC && deck.getOwnerId() != null) {
            throw new DeckNotFoundException("Deck not found: " + deck.getDeckId());
        }
    }

    private static DeckStatus parseStatus(String statusStr) {
        if (statusStr == null || statusStr.isBlank()) {
            return null;
        }
        try {
            return DeckStatus.valueOf(statusStr.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "Invalid status filter");
        }
    }

    private static String sanitizeNote(String note) {
        if (note == null) {
            return null;
        }
        String cleaned = note.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "").strip();
        if (cleaned.length() > 500) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "note must be <= 500 characters");
        }
        return cleaned;
    }

    private AdminDeckSummaryView toSummary(Deck deck) {
        long cardCount = flashcardStore.countByDeckId(deck.getDeckId());
        String ownerType = deck.getOwnerId() == null ? "SYSTEM" : "USER";
        AdminOwnerSummary owner = deck.getOwnerId() == null ? null : new AdminOwnerSummary(deck.getOwnerId(), null);
        return new AdminDeckSummaryView(
                deck.getDeckId(), deck.getSlug(), deck.getTitle(), deck.getDescription(),
                deck.getCategory(), deck.getCefrLevel(), ownerType, owner,
                deck.getVisibility().name(), deck.getStatus().name(), deck.getVersion(),
                cardCount, deck.getLicense(), deck.getAuthorAttribution(),
                deck.getRemovedAt(), deck.getRemovedReasonCode(), deck.getRemovedNote(),
                deck.getCreatedAt(), deck.getUpdatedAt());
    }
}
