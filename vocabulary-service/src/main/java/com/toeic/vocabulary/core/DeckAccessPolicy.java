package com.toeic.vocabulary.core;

import static com.toeic.vocabulary.core.DeckStatus.*;
import static com.toeic.vocabulary.core.DeckVisibility.PUBLIC;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public final class DeckAccessPolicy {
    enum Action { READ, STUDY, EDIT, PUBLISH, UNPUBLISH, ARCHIVE, UNARCHIVE, DELETE, RESTORE, COPY, EXPORT, IMPORT }

    public interface Actor {
        UUID userId();
        boolean hasRole(String role);
    }

    record Access(UUID userId, boolean admin, boolean teacher, Instant now, boolean hasProgress) {
        Access(Actor actor, Instant now, boolean hasProgress) {
            this(actor.userId(), actor.hasRole("ADMIN"), actor.hasRole("TEACHER"), now, hasProgress);
        }

        boolean owns(Deck deck) {
            return userId.equals(deck.getOwnerId());
        }
    }

    public void check(Access access, Deck deck, Action action) {
        boolean owner = access.owns(deck);
        boolean admin = access.admin();
        boolean adminSystem = admin && deck.getOwnerId() == null;
        boolean publicDeck = deck.getVisibility() == PUBLIC;
        boolean canManage = owner || adminSystem;
        DeckStatus status = deck.getStatus();

        boolean allowed = switch (action) {
            case READ -> (admin && (publicDeck || adminSystem))
                    || (owner && (status != DELETED || withinTrashWindow(deck, access.now())))
                    || (publicDeck && (status == ACTIVE
                        || (access.hasProgress() && (status == ARCHIVED || status == REMOVED))));
            case STUDY -> (status == ACTIVE && (publicDeck || owner))
                    || (status == ARCHIVED && (owner || (publicDeck && access.hasProgress())));
            case EDIT -> (status == ACTIVE && canManage) || (status == ARCHIVED && owner);
            case ARCHIVE, UNARCHIVE, RESTORE -> owner;
            case PUBLISH, UNPUBLISH, DELETE -> canManage;
            case COPY -> (status == ACTIVE && (publicDeck || owner)) || (status == ARCHIVED && owner);
            case EXPORT -> (status == ACTIVE && (publicDeck || owner))
                    || (status == ARCHIVED && owner)
                    || (status == DELETED && owner && withinTrashWindow(deck, access.now()));
            case IMPORT -> canManage && status != REMOVED;
        };
        if (!allowed) {
            throw new DeckNotFoundException("Deck not found: " + deck.getDeckId());
        }
        if (action == Action.PUBLISH && !(adminSystem || access.teacher())) {
            throw new DeckOperationException(403, "PUBLISH_NOT_ALLOWED", "This actor cannot publish decks");
        }
    }

    static boolean withinTrashWindow(Deck deck, Instant now) {
        return deck.getDeletedAt() != null && !now.isAfter(deck.getDeletedAt().plus(Duration.ofDays(30)));
    }
}
