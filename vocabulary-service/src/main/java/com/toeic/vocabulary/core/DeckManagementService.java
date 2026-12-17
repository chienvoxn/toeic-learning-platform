package com.toeic.vocabulary.core;

import static com.toeic.vocabulary.core.DeckStatus.*;
import static com.toeic.vocabulary.core.DeckVisibility.*;

import com.toeic.vocabulary.core.DeckAccessPolicy.Actor;
import com.toeic.vocabulary.core.DeckAccessPolicy.Action;
import com.toeic.vocabulary.core.VocabularyViews.*;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeckManagementService {
    private static final Set<String> CATEGORIES = Set.of("BUSINESS", "OFFICE", "TRAVEL", "SHOPPING", "FINANCE", "OTHER");
    private static final Pattern VERSION = Pattern.compile("[0-9]+|\"[0-9]+\"");
    private static final Pattern UNSAFE_TEXT = Pattern.compile("[\\p{Cc}<>]");

    private final DeckStore decks;
    private final FlashcardStore cards;
    private final AdvisoryLockManager locks;
    private final VocabularyApplicationService vocabulary;
    private final Clock clock;
    private final DeckAccessPolicy access = new DeckAccessPolicy();

    public DeckManagementService(DeckStore decks, FlashcardStore cards, AdvisoryLockManager locks,
                                 VocabularyApplicationService vocabulary, Clock clock) {
        this.decks = decks;
        this.cards = cards;
        this.locks = locks;
        this.vocabulary = vocabulary;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DeckDetailView create(Actor actor, DeckMetadata input) {
        boolean system = Boolean.TRUE.equals(input.system());
        if (system && !actor.hasRole("ADMIN")) {
            throw new DeckOperationException(403, "FORBIDDEN", "Only administrators can create system decks");
        }
        validateMetadata(input, true);
        if (!system) checkQuota(actor);
        Deck deck = Deck.create(system ? null : actor.userId(), input, clock.instant());
        decks.create(deck);
        return vocabulary.deckDetail(actor.userId(), deck);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DeckDetailView copy(Actor actor, UUID sourceId, String titleOverride) {
        Instant now = clock.instant();
        Deck source = decks.findById(sourceId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + sourceId));
        access.check(new DeckAccessPolicy.Access(actor, now, false), source, Action.COPY);
        if (titleOverride != null && !titleOverride.isBlank()) {
            text(titleOverride, 160, true);
        }
        checkQuota(actor);
        List<Flashcard> sourceCards = cards.findByDeckIdOrderByPosition(sourceId);
        if (sourceCards.size() > 1000) {
            throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Deck card quota exceeded",
                    Map.of("limit", 1000, "current", sourceCards.size()));
        }
        locks.acquireTransactionAdvisoryLock("card-owner:" + actor.userId());
        int totalOwnedCards = cards.countActiveByOwnerId(actor.userId());
        if (totalOwnedCards + sourceCards.size() > 10000) {
            throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Total card quota exceeded",
                    Map.of("limit", 10000, "current", totalOwnedCards));
        }
        Deck copy = Deck.copyFrom(actor.userId(), source, titleOverride, now);
        decks.create(copy);
        int pos = 1;
        for (Flashcard srcCard : sourceCards) {
            cards.save(Flashcard.copyFrom(copy.getDeckId(), pos++, srcCard, now));
        }
        return vocabulary.deckDetail(actor.userId(), copy);
    }

    @Transactional(readOnly = true)
    public List<DeckSummaryView> mine(Actor actor, DeckStatus status) {
        if (status == REMOVED) throw bad("VALIDATION_ERROR", "Invalid mine status");
        return decks.findMine(actor.userId(), status, clock.instant().minus(Duration.ofDays(30)))
                .stream().map(deck -> vocabulary.deckSummary(actor.userId(), deck)).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DeckDetailView edit(Actor actor, UUID id, String match, DeckMetadata input) {
        Instant now = clock.instant();
        Deck deck = lock(actor, id, match, Action.EDIT, now);
        validateMetadata(input, false);
        deck.updateMetadata(input, now);
        return vocabulary.deckDetail(actor.userId(), deck);
    }

    public enum LifecycleAction { PUBLISH, UNPUBLISH, ARCHIVE, UNARCHIVE, DELETE, RESTORE }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DeckDetailView transition(Actor actor, UUID id, String match, LifecycleAction action,
                                     PublishDeckRequest publication) {
        Instant now = clock.instant();
        Deck deck = lock(actor, id, match, Action.valueOf(action.name()), now);
        DeckStatus oldStatus = deck.getStatus();
        DeckVisibility oldVisibility = deck.getVisibility();
        DeckStatus nextStatus = oldStatus;
        DeckVisibility nextVisibility = oldVisibility;
        switch (action) {
            case PUBLISH -> {
                requireState(oldStatus == ACTIVE && oldVisibility == PRIVATE);
                validatePublication(deck, publication);
                nextVisibility = PUBLIC;
            }
            case UNPUBLISH -> {
                requireState(oldStatus == ACTIVE && oldVisibility == PUBLIC);
                nextVisibility = PRIVATE;
            }
            case ARCHIVE -> {
                requireState(oldStatus == ACTIVE);
                nextStatus = ARCHIVED;
            }
            case UNARCHIVE -> {
                requireState(oldStatus == ARCHIVED);
                nextStatus = ACTIVE;
            }
            case DELETE -> {
                requireState(oldStatus == ACTIVE || oldStatus == ARCHIVED);
                nextStatus = DELETED;
            }
            case RESTORE -> {
                requireState(oldStatus == DELETED);
                if (!DeckAccessPolicy.withinTrashWindow(deck, now) || deck.getRemovedAt() != null) {
                    throw conflict("RESTORE_WINDOW_EXPIRED", "Deck is no longer eligible for restoration");
                }
                checkQuota(actor);
                nextStatus = ACTIVE;
                nextVisibility = PRIVATE;
            }
        }

        deck.transition(nextStatus, nextVisibility, action == LifecycleAction.PUBLISH ? publication : null, actor.userId(), now);
        String role = deck.getOwnerId() == null || actor.hasRole("ADMIN") ? "ADMIN"
                : actor.hasRole("TEACHER") ? "TEACHER" : "LEARNER";
        decks.audit(deck, actor.userId(), role, action.name(), oldStatus, oldVisibility, now);
        return action == LifecycleAction.DELETE ? null : vocabulary.deckDetail(actor.userId(), deck);
    }

    private Deck lock(Actor actor, UUID id, String match, Action action, Instant now) {
        Deck deck = decks.lockForUpdate(id).orElseThrow(() -> new DeckNotFoundException("Deck not found: " + id));
        access.check(new DeckAccessPolicy.Access(actor, now, false), deck, action);
        if (match == null) {
            throw new DeckOperationException(428, "IF_MATCH_REQUIRED", "If-Match is required");
        }
        if (!VERSION.matcher(match).matches()) throw bad("VALIDATION_ERROR", "Invalid If-Match version");
        long expected;
        try {
            expected = Long.parseLong(match.replace("\"", ""));
        } catch (NumberFormatException ex) {
            throw bad("VALIDATION_ERROR", "Invalid If-Match version");
        }
        if (expected != deck.getVersion()) throw new StaleVersionException("Deck version has changed");
        return deck;
    }

    private void checkQuota(Actor actor) {
        int limit;
        if (actor.hasRole("TEACHER")) {
            limit = 200;
        } else if (actor.hasRole("LEARNER")) {
            limit = 50;
        } else {
            return;
        }
        locks.acquireTransactionAdvisoryLock("deck-owner:" + actor.userId());
        int current = decks.countOwned(actor.userId());
        if (current >= limit) {
            throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Deck quota exceeded",
                    Map.of("limit", limit, "current", current));
        }
    }

    private void validatePublication(Deck deck, PublishDeckRequest input) {
        if (deck.getCopiedFromDeckId() != null) throw conflict("COPY_NOT_PUBLISHABLE", "Copied decks cannot be published");
        if (cards.countByDeckId(deck.getDeckId()) == 0) throw conflict("DECK_EMPTY", "Deck must contain a card");
        if (input == null || input.license() == null || input.license().isBlank()
                || input.authorAttribution() == null || input.authorAttribution().isBlank()) {
            throw bad("LICENSE_REQUIRED", "License and author attribution are required");
        }
        if (!Boolean.TRUE.equals(input.rightsConfirmed())) {
            throw bad("RIGHTS_NOT_CONFIRMED", "Publication rights must be confirmed");
        }
        text(input.license(), 64, true);
        text(input.authorAttribution(), 300, true);
        text(input.sourceNote(), 500, false);
    }

    private static void validateMetadata(DeckMetadata input, boolean create) {
        text(input.title(), 160, create || input.title() != null);
        text(input.description(), 500, false);
        text(input.cefrLevel(), 10, create || input.cefrLevel() != null);
        if ((create && input.description() == null) || ((create || input.category() != null)
                && (input.category() == null || !CATEGORIES.contains(input.category())))) {
            throw bad("VALIDATION_ERROR", "Invalid description or category");
        }
        if (create && (input.license() != null || input.authorAttribution() != null || input.sourceNote() != null)
                || !create && input.system() != null) {
            throw bad("VALIDATION_ERROR", "Unexpected deck metadata");
        }
        text(input.license(), 64, false);
        text(input.authorAttribution(), 300, false);
        text(input.sourceNote(), 500, false);
    }

    private static void text(String value, int max, boolean required) {
        if ((required && (value == null || value.isBlank())) || (value != null
                && (value.codePointCount(0, value.length()) > max || UNSAFE_TEXT.matcher(value).find()))) {
            throw bad("VALIDATION_ERROR", "Invalid deck text");
        }
    }

    private static void requireState(boolean valid) {
        if (!valid) throw conflict("INVALID_STATE_TRANSITION", "Invalid deck state transition");
    }

    private static DeckOperationException bad(String code, String message) {
        return new DeckOperationException(400, code, message);
    }

    private static DeckOperationException conflict(String code, String message) {
        return new DeckOperationException(409, code, message);
    }
}
