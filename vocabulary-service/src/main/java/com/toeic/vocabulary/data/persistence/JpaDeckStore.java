package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Deck;
import com.toeic.vocabulary.core.DeckStatus;
import com.toeic.vocabulary.core.DeckStore;
import com.toeic.vocabulary.core.DeckVisibility;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JpaDeckStore implements DeckStore {
    private final DeckRepo deckRepo;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public JpaDeckStore(DeckRepo deckRepo, EntityManager entityManager, JdbcTemplate jdbc) {
        this.deckRepo = deckRepo;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    @Override
    public List<Deck> findPublishedDecks(String category) {
        return list(category, null, true, 0, Integer.MAX_VALUE);
    }

    @Override
    public Optional<Deck> findPublishedDeckById(UUID deckId) {
        return deckRepo.findPublic(deckId);
    }

    @Override
    public boolean isPublishedDeck(UUID deckId) {
        return findPublishedDeckById(deckId).isPresent();
    }

    @Override
    public Optional<Deck> findById(UUID deckId) {
        return deckRepo.findById(deckId);
    }

    @Override
    public Optional<Deck> lockForUpdate(UUID deckId) {
        return deckRepo.lockForUpdate(deckId);
    }

    @Override
    public Optional<Deck> lockForStudy(UUID learnerId, UUID cardId) {
        return deckRepo.lockForStudy(learnerId, cardId);
    }

    @Override
    public boolean hasProgress(UUID learnerId, UUID deckId) {
        return deckRepo.hasProgress(learnerId, deckId);
    }

    @Override
    public List<Deck> list(String category, UUID owner, boolean includePublic, int page, int size) {
        String filter = category == null ? "" : category.strip().toUpperCase(Locale.ROOT);
        return deckRepo.list(filter.isEmpty() || filter.equals("ALL") ? null : filter,
                owner, includePublic, (long) page * size, size);
    }

    @Override
    public List<Deck> findMine(UUID owner, DeckStatus status, Instant trashCutoff) {
        return deckRepo.findMine(owner, status, trashCutoff);
    }

    @Override
    public int countOwned(UUID owner) {
        return deckRepo.countByOwnerIdAndStatusNot(owner, DeckStatus.DELETED);
    }

    @Override
    public void create(Deck deck) {
        entityManager.persist(deck);
    }

    @Override
    public void audit(Deck deck, UUID actorId, String role, String action,
                      DeckStatus previousStatus, DeckVisibility previousVisibility, Instant now) {
        jdbc.update("""
                INSERT INTO deck_audit (deck_id, actor_id, actor_role, action, from_status, from_visibility,
                    to_status, to_visibility, at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, deck.getDeckId(), actorId, role, action, previousStatus.name(), previousVisibility.name(),
                deck.getStatus().name(), deck.getVisibility().name(), Timestamp.from(now));
    }
}
