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

        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password));
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");

        assertThat(history).hasSize(BASELINE.size());
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
        for (int i = 0; i < BASELINE.size(); i++) {
            BaselineEntry expected = BASELINE.get(i);
            Map<String, Object> actual = history.get(i);
            assertThat(actual.get("version")).isEqualTo(expected.version());
            assertThat(actual.get("description")).isEqualTo(expected.description());
            assertThat(((Number) actual.get("checksum")).intValue()).isEqualTo(expected.checksum());
        }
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
