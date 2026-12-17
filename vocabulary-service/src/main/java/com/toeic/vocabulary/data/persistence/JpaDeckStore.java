package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.Deck;
import com.toeic.vocabulary.core.DeckStatus;
import com.toeic.vocabulary.core.DeckStore;
import com.toeic.vocabulary.core.DeckVisibility;
import com.toeic.vocabulary.core.VocabularyViews;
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
        audit(deck, actorId, role, action, previousStatus, previousVisibility, null, null, now);
    }

    @Override
    public void audit(Deck deck, UUID actorId, String role, String action,
                      DeckStatus previousStatus, DeckVisibility previousVisibility,
                      String reasonCode, String note, Instant now) {
        jdbc.update("""
                INSERT INTO deck_audit (deck_id, actor_id, actor_role, action, from_status, from_visibility,
                    to_status, to_visibility, reason_code, note, at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, deck.getDeckId(), actorId, role, action, previousStatus.name(), previousVisibility.name(),
                deck.getStatus().name(), deck.getVisibility().name(), reasonCode, note, Timestamp.from(now));
    }

    @Override
    public List<Deck> findAdminDecks(String scope, DeckStatus status, String query, int page, int size) {
        StringBuilder jpql = new StringBuilder("SELECT d FROM Deck d WHERE ");
        jpql.append(adminScopePredicate(scope));
        if (status != null) {
            jpql.append(" AND d.status = :status");
        }
        if (query != null && !query.isBlank()) {
            jpql.append(" AND (LOWER(d.title) LIKE :q ESCAPE '\\' OR LOWER(d.slug) LIKE :q ESCAPE '\\')");
        }
        jpql.append(" ORDER BY d.updatedAt DESC, d.deckId ASC");
        long offset = (long) page * size;
        if (offset > Integer.MAX_VALUE) {
            return List.of();
        }
        var typed = entityManager.createQuery(jpql.toString(), Deck.class);
        if (status != null) {
            typed.setParameter("status", status);
        }
        if (query != null && !query.isBlank()) {
            typed.setParameter("q", "%" + escapeLike(query.strip().toLowerCase(Locale.ROOT)) + "%");
        }
        typed.setFirstResult((int) offset);
        typed.setMaxResults(size);
        return typed.getResultList();
    }

    @Override
    public long countAdminDecks(String scope, DeckStatus status, String query) {
        StringBuilder jpql = new StringBuilder("SELECT COUNT(d) FROM Deck d WHERE ");
        jpql.append(adminScopePredicate(scope));
        if (status != null) {
            jpql.append(" AND d.status = :status");
        }
        if (query != null && !query.isBlank()) {
            jpql.append(" AND (LOWER(d.title) LIKE :q ESCAPE '\\' OR LOWER(d.slug) LIKE :q ESCAPE '\\')");
        }
        var typed = entityManager.createQuery(jpql.toString(), Long.class);
        if (status != null) {
            typed.setParameter("status", status);
        }
        if (query != null && !query.isBlank()) {
            typed.setParameter("q", "%" + escapeLike(query.strip().toLowerCase(Locale.ROOT)) + "%");
        }
        return typed.getSingleResult();
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String adminScopePredicate(String scope) {
        if ("SYSTEM".equalsIgnoreCase(scope)) {
            return "d.ownerId IS NULL";
        }
        return "d.visibility = com.toeic.vocabulary.core.DeckVisibility.PUBLIC";
    }

    @Override
    public List<VocabularyViews.DeckAuditEntryView> findAuditEntries(UUID deckId) {
        return jdbc.query("""
                SELECT audit_id, deck_id, actor_id, actor_role, action, from_status, from_visibility,
                       to_status, to_visibility, reason_code, note, at
                FROM deck_audit
                WHERE deck_id = ?
                ORDER BY at DESC, audit_id DESC
                """,
                (rs, rowNum) -> new VocabularyViews.DeckAuditEntryView(
                        rs.getLong("audit_id"),
                        rs.getObject("deck_id", UUID.class),
                        rs.getObject("actor_id", UUID.class),
                        rs.getString("actor_role"),
                        rs.getString("action"),
                        rs.getString("from_status"),
                        rs.getString("from_visibility"),
                        rs.getString("to_status"),
                        rs.getString("to_visibility"),
                        rs.getString("reason_code"),
                        rs.getString("note"),
                        rs.getTimestamp("at").toInstant()
                ),
                deckId);
    }
}
