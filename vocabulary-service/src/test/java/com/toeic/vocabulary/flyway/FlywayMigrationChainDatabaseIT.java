package com.toeic.vocabulary.flyway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class FlywayMigrationChainDatabaseIT {
    private static final Path MIGRATION_DIR = Path.of("src/main/resources/db/migration");

    private record BaselineEntry(String version, String description, int checksum) {}

    private static final List<BaselineEntry> BASELINE = List.of(
            new BaselineEntry("1", "vocabulary schema", 1233111718),
            new BaselineEntry("2", "seed toeic vocabulary", 1141603927)
    );

    private static String url;
    private static String user;
    private static String password;
    private static final List<String> CREATED_SCHEMAS = new ArrayList<>();

    @BeforeAll
    static void requireDatabase() {
        url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        user = System.getenv("TOEIC_VOCAB_TEST_DB_USER");
        password = System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD");
        assertThat(url).as("TOEIC_VOCAB_TEST_DB_URL must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(user).as("TOEIC_VOCAB_TEST_DB_USER must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(password).as("TOEIC_VOCAB_TEST_DB_PASSWORD must be set for FlywayMigrationChainDatabaseIT").isNotNull();
    }

    @AfterAll
    static void cleanupSchemas() {
        if (url == null || user == null || password == null) {
            return;
        }
        JdbcTemplate rootJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        for (String schema : CREATED_SCHEMAS) {
            rootJdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private static String newSchema() {
        String schema = "flyway_chain_vocab_" + UUID.randomUUID().toString().replace("-", "");
        CREATED_SCHEMAS.add(schema);
        return schema;
    }

    @Test
    void emptyDatabaseMigratesFullChainAndMatchesBaseline() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");

        assertThat(history).hasSize(BASELINE.size() + 4);
        assertThat(history.getLast().get("version")).isEqualTo("6");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
        for (int i = 0; i < BASELINE.size(); i++) {
            BaselineEntry expected = BASELINE.get(i);
            Map<String, Object> actual = history.get(i);
            assertThat(actual.get("version")).isEqualTo(expected.version());
            assertThat(actual.get("description")).isEqualTo(expected.description());
            assertThat(((Number) actual.get("checksum")).intValue()).isEqualTo(expected.checksum());
        }

        UUID deck = jdbc.queryForObject("SELECT deck_id FROM decks ORDER BY display_order LIMIT 1", UUID.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE decks SET visibility = 'PRIVATE' WHERE deck_id = ?", deck))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        String duplicatePosition = """
                INSERT INTO flashcards (card_id, deck_id, position, english_word, ipa, part_of_speech,
                    vietnamese_meaning, example_sentence_en, example_sentence_vi)
                VALUES (gen_random_uuid(), ?, 1, 'replacement', '', '', 'replacement', '', '')
                """;
        assertThatThrownBy(() -> jdbc.update(duplicatePosition, deck))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("UPDATE flashcards SET deleted_at = now() WHERE deck_id = ? AND position = 1", deck);
        assertThat(jdbc.update(duplicatePosition, deck)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flashcards WHERE deck_id = ? AND position = 1",
                Integer.class, deck)).isEqualTo(2);
    }

    @Test
    void v5UpgradeKeepsSeedLearnerProgressReviewOutboxAndSavedCards() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("5").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        jdbc.update("UPDATE decks SET published = false WHERE display_order = 1");
        String deckColumns = "deck_id, slug, title, description, category, cefr_level, published, display_order, created_at";
        String cardColumns = "card_id, deck_id, position, english_word, ipa, part_of_speech, vietnamese_meaning, "
                + "example_sentence_en, example_sentence_vi, toeic_tip, created_at";
        var decks = jdbc.queryForList("SELECT " + deckColumns + " FROM decks ORDER BY deck_id");
        var cards = jdbc.queryForList("SELECT " + cardColumns + " FROM flashcards ORDER BY card_id");
        assertThat(decks).hasSize(5);
        assertThat(cards).hasSize(100);
        jdbc.update("""
                INSERT INTO learner_card_progress
                    (progress_id, learner_id, card_id, state, due_at, last_reviewed_at, review_count, version)
                VALUES (?, ?, ?, 'REVIEW', now(), now(), 3, 3)
                """, UUID.randomUUID(), UUID.randomUUID(), cards.getFirst().get("card_id"));
        var progress = jdbc.queryForList("SELECT * FROM learner_card_progress");
        jdbc.update("""
                INSERT INTO outbox_events
                    (event_id, aggregate_type, aggregate_id, event_type, routing_key, payload, occurred_at)
                VALUES (?, 'review', ?, 'completed', 'vocabulary.review.completed', '{"fixture":true}', now())
                """, UUID.randomUUID(), UUID.randomUUID());
        var outbox = jdbc.queryForList("SELECT * FROM outbox_events");

        UUID learner = UUID.randomUUID();
        UUID savedDeck = UUID.randomUUID();
        Object card = cards.getFirst().get("card_id");
        jdbc.update("INSERT INTO learner_saved_decks (learner_id, deck_id) VALUES (?, ?)", learner, savedDeck);
        jdbc.update("INSERT INTO learner_saved_cards (learner_id, card_id, saved_at) VALUES (?, ?, now())", learner, card);
        jdbc.update("""
                INSERT INTO review_logs (review_id, request_id, learner_id, card_id, deck_id, rating, quality,
                    prev_state, new_state, prev_interval_days, new_interval_days, interval_duration_seconds,
                    prev_ease_factor, new_ease_factor, due_at, reviewed_at, version)
                VALUES (?, ?, ?, ?, ?, 'GOOD', 4, 'NEW', 'REVIEW', 0, 1, 86400, 2.50, 2.50, now(), now(), 1)
                """, UUID.randomUUID(), UUID.randomUUID(), learner, card, cards.getFirst().get("deck_id"));
        var logs = jdbc.queryForList("SELECT * FROM review_logs");
        var saved = jdbc.queryForList("SELECT * FROM learner_saved_cards");

        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        assertThat(jdbc.queryForList("SELECT * FROM learner_saved_cards")).isEqualTo(saved);
        assertThat(jdbc.queryForList("SELECT * FROM review_logs")).isEqualTo(logs);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM decks WHERE status = 'ACTIVE' AND owner_id IS NULL
                    AND published = (visibility = 'PUBLIC') AND license = 'PROJECT_OWNED' AND source_note = 'seed V2'
                """, Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT " + deckColumns + " FROM decks ORDER BY deck_id")).isEqualTo(decks);
        assertThat(jdbc.queryForList("SELECT " + cardColumns + " FROM flashcards ORDER BY card_id")).isEqualTo(cards);
        assertThat(jdbc.queryForList("SELECT * FROM learner_card_progress")).isEqualTo(progress);
        assertThat(jdbc.queryForList("SELECT * FROM outbox_events")).isEqualTo(outbox);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM flashcards WHERE card_id = ?", card))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForList("SELECT card_id FROM learner_saved_cards")).hasSize(1);
    }

    @Test
    void exactHeadwordPredicateCanUseBtreeIndex() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));

        // The seed has only 100 cards. Disable sequential scans to test index eligibility
        // independently of PostgreSQL's cost estimate for this small table.
        String plan = jdbc.execute((ConnectionCallback<String>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET enable_seqscan = off");
            }
            try (var statement = connection.prepareStatement("""
                    EXPLAIN SELECT f.* FROM flashcards f
                    JOIN decks d ON d.deck_id = f.deck_id
                    WHERE d.published = true AND lower(f.english_word) = ?
                    ORDER BY d.display_order, d.deck_id, f.position, f.card_id
                    LIMIT 1
                    """)) {
                statement.setString(1, "obligated");
                try (var rows = statement.executeQuery()) {
                    var result = new StringBuilder();
                    while (rows.next()) {
                        result.append(rows.getString(1)).append('\n');
                    }
                    return result.toString();
                }
            }
        });
        assertThat(plan).contains("flashcards_lookup_headword_idx");
    }

    @Test
    void tamperedMigrationChecksumFailsValidation(@TempDir Path tempMigrations) throws IOException {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        copyMigrations(tempMigrations);
        Path v1 = tempMigrations.resolve("V1__vocabulary_schema.sql");
        Files.writeString(v1, Files.readString(v1) + "\n-- tampered checksum\n");

        Flyway tampered = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(tampered::validate).isInstanceOf(FlywayException.class);
    }

    @Test
    void missingAppliedMigrationFailsValidation(@TempDir Path tempMigrations) throws IOException {
        String schema = newSchema();
        copyMigrations(tempMigrations);
        // Keep a higher resolved version so Flyway classifies the deleted migration as missing.
        Files.writeString(tempMigrations.resolve("V999999__test_validation_marker.sql"), "SELECT 1;");
        Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load()
                .migrate();
        Files.delete(tempMigrations.resolve("V2__seed_toeic_vocabulary.sql"));

        Flyway missing = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(missing::validate)
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("Detected applied migration not resolved locally: 2.");
    }

    private static void copyMigrations(Path targetDir) throws IOException {
        try (var stream = Files.list(MIGRATION_DIR)) {
            for (Path file : stream.toList()) {
                if (Files.isRegularFile(file)) {
                    Files.copy(file, targetDir.resolve(file.getFileName()));
                }
            }
        }
    }
}
