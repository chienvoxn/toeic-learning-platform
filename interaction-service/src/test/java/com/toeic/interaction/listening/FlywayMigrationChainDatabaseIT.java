package com.toeic.interaction.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class FlywayMigrationChainDatabaseIT {
    private static final Path MIGRATION_DIR = Path.of("src/main/resources/db/migration");

    private record BaselineEntry(String version, String description, int checksum) {}

    // Baseline V1..V3 tại SHA 410ebb80 (đã xác nhận khớp flyway_schema_history trên PostgreSQL CI)
    private static final List<BaselineEntry> BASELINE_V1_V3 = List.of(
            new BaselineEntry("1", "interactions", 2145479901),
            new BaselineEntry("2", "activities", 1364072132),
            new BaselineEntry("3", "listening progress", 1991170754)
    );

    private static String url;
    private static String user;
    private static String password;
    private static final List<String> CREATED_SCHEMAS = new ArrayList<>();

    @BeforeAll
    static void requireDatabase() {
        url = System.getenv("TOEIC_INTERACTION_TEST_DB_URL");
        user = System.getenv("TOEIC_INTERACTION_TEST_DB_USER");
        password = System.getenv("TOEIC_INTERACTION_TEST_DB_PASSWORD");
        assertThat(url).as("TOEIC_INTERACTION_TEST_DB_URL must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(user).as("TOEIC_INTERACTION_TEST_DB_USER must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(password).as("TOEIC_INTERACTION_TEST_DB_PASSWORD must be set for FlywayMigrationChainDatabaseIT").isNotNull();
        assertThat(url).as("Use a loopback PostgreSQL phase3b_* test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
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
        String schema = "flyway_chain_interaction_" + UUID.randomUUID().toString().replace("-", "");
        CREATED_SCHEMAS.add(schema);
        return schema;
    }

    private static JdbcTemplate jdbcForSchema(String schema) {
        return new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password));
    }

    @Test
    void emptyDatabaseMigratesFullChainAndMatchesBaseline() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        JdbcTemplate jdbc = jdbcForSchema(schema);
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");

        assertThat(history).hasSize(5);
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
        for (int i = 0; i < BASELINE_V1_V3.size(); i++) {
            BaselineEntry expected = BASELINE_V1_V3.get(i);
            Map<String, Object> actual = history.get(i);
            assertThat(actual.get("version")).isEqualTo(expected.version());
            assertThat(actual.get("description")).isEqualTo(expected.description());
            assertThat(((Number) actual.get("checksum")).intValue())
                    .as("Checksum mismatch for V%s (%s)", expected.version(), expected.description())
                    .isEqualTo(expected.checksum());
        }
        assertThat(history.get(3).get("version")).isEqualTo("4");
        assertThat(history.get(3).get("description")).isEqualTo("listening exercises");
        assertThat(history.get(4).get("description")).isEqualTo("game");
        assertThat(jdbc.queryForList("""
                SELECT tablename FROM pg_tables WHERE schemaname = current_schema()
                """, String.class)).contains("game_processed_events", "xp_ledger", "daily_xp",
                "learner_active_day", "learner_game_state", "learner_badge", "daily_goal_award");
    }

    @Test
    void upgradeFromV3PreservesExistingProgressAndNotes() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("3").load().migrate();

        JdbcTemplate jdbc = jdbcForSchema(schema);
        List<Map<String, Object>> beforeHistory = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(beforeHistory).hasSize(3);

        UUID userId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID noteId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-01T00:00:00Z");

        jdbc.update("""
                INSERT INTO listening_progress (user_id, lesson_id, last_position_ms, max_position_ms, completed, playback_rate, updated_at)
                VALUES (?, ?, 12000, 15000, TRUE, 1.25, ?)
                """, userId, lessonId, Timestamp.from(now));

        jdbc.update("""
                INSERT INTO listening_notes (note_id, user_id, lesson_id, position_ms, body, version, created_at, updated_at)
                VALUES (?, ?, ?, 5000, 'V3 note preserved', 1, ?, ?)
                """, noteId, userId, lessonId, Timestamp.from(now), Timestamp.from(now));

        // Nâng cấp từ V3 lên mới nhất (chỉ áp V4)
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        List<Map<String, Object>> afterHistory = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(afterHistory).hasSize(5);
        for (int i = 0; i < 3; i++) {
            assertThat(afterHistory.get(i)).isEqualTo(beforeHistory.get(i));
        }
        assertThat(afterHistory.get(3).get("version")).isEqualTo("4");
        assertThat(afterHistory.get(3).get("success")).isEqualTo(true);

        Integer progressCount = jdbc.queryForObject("SELECT count(*) FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Integer.class, userId, lessonId);
        Integer noteCount = jdbc.queryForObject("SELECT count(*) FROM listening_notes WHERE note_id = ?",
                Integer.class, noteId);
        assertThat(progressCount).isEqualTo(1);
        assertThat(noteCount).isEqualTo(1);
    }

    @Test
    void upgradeFromV4PreservesDataAndChecksums() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("4").load().migrate();
        JdbcTemplate jdbc = jdbcForSchema(schema);
        UUID learnerId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO listening_progress
                    (user_id, lesson_id, last_position_ms, max_position_ms, completed, playback_rate, updated_at)
                VALUES (?, ?, 1000, 2000, TRUE, 1.25, CURRENT_TIMESTAMP)
                """, learnerId, lessonId);
        String history = """
                SELECT version, checksum FROM flyway_schema_history
                WHERE version IS NOT NULL AND version <> '5' ORDER BY installed_rank
                """;
        var baseline = jdbc.queryForList(history);
        assertThat(baseline).hasSize(4);

        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();
        assertThat(jdbc.queryForList(history)).isEqualTo(baseline);
        assertThat(jdbc.queryForObject("""
                SELECT max_position_ms FROM listening_progress WHERE user_id = ? AND lesson_id = ?
                """, Long.class, learnerId, lessonId)).isEqualTo(2000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM xp_ledger", Long.class)).isZero();
    }

    @Test
    void tamperedMigrationChecksumFailsValidation(@TempDir Path tempMigrations) throws IOException {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        copyMigrations(tempMigrations);
        Path v1 = tempMigrations.resolve("V1__interactions.sql");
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
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        copyMigrations(tempMigrations);
        Files.delete(tempMigrations.resolve("V2__activities.sql"));

        Flyway missing = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(missing::validate).isInstanceOf(FlywayException.class);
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
