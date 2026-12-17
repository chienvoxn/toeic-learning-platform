package com.toeic.vocabulary.data.persistence;

import static com.toeic.vocabulary.data.persistence.PublicLibraryQueries.PUBLIC_CARD;

import com.toeic.vocabulary.core.SavedCardStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcSavedCardStore implements SavedCardStore {
    private final JdbcTemplate jdbc;

    public JdbcSavedCardStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findDeckId(UUID learnerId) {
        return jdbc.query("SELECT deck_id FROM learner_saved_decks WHERE learner_id = ?",
                (rs, row) -> rs.getObject("deck_id", UUID.class), learnerId).stream().findFirst();
    }

    @Override
    public boolean isSaved(UUID learnerId, UUID cardId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM learner_saved_cards WHERE learner_id = ? AND card_id = ?)
                """, Boolean.class, learnerId, cardId));
    }

    @Override
    public int count(UUID learnerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM learner_saved_cards WHERE learner_id = ?",
                Integer.class, learnerId);
    }

    @Override
    public boolean lockPublishedSource(UUID cardId) {
        return !jdbc.query("""
                SELECT f.card_id FROM flashcards f JOIN decks d ON d.deck_id = f.deck_id
                WHERE f.card_id = ? AND """ + " " + PUBLIC_CARD + """

                FOR SHARE OF d, f
                """, (rs, row) -> rs.getObject("card_id", UUID.class), cardId).isEmpty();
    }

    @Override
    public UUID getOrCreateDeck(UUID learnerId) {
        jdbc.update("""
                INSERT INTO learner_saved_decks (learner_id, deck_id) VALUES (?, ?)
                ON CONFLICT (learner_id) DO NOTHING
                """, learnerId, UUID.randomUUID());
        return findDeckId(learnerId).orElseThrow();
    }

    @Override
    public boolean insert(UUID learnerId, UUID cardId, Instant now) {
        return jdbc.update("""
                INSERT INTO learner_saved_cards (learner_id, card_id, saved_at) VALUES (?, ?, ?)
                ON CONFLICT (learner_id, card_id) DO NOTHING
                """, learnerId, cardId, Timestamp.from(now)) == 1;
    }
}
