package com.toeic.content.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.data.persistence.ContentProvenance;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSource;
import com.toeic.content.data.persistence.ContentSourceRepository;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ContentProvenanceDatabaseIT {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-03T00:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final String SCHEMA = "content_provenance_" + UUID.randomUUID().toString().replace("-", "");
    private static JdbcTemplate root;
    private static JdbcTemplate jdbc;
    private static ContentSourceRepository sources;
    private static ContentProvenanceRepository provenance;

    @BeforeAll
    static void migrate() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).as("Use a loopback phase3b_* PostgreSQL test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        assertThat(user).as("TOEIC_CONTENT_TEST_DB_USER").isNotBlank();
        assertThat(password).as("TOEIC_CONTENT_TEST_DB_PASSWORD").isNotNull();
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        Flyway.configure().dataSource(url, user, password).schemas(SCHEMA).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + SCHEMA, user, password));
        sources = new ContentSourceRepository(jdbc);
        provenance = new ContentProvenanceRepository(jdbc);
    }

    @AfterAll
    static void cleanup() {
        if (root != null) {
            root.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void sourceInsertAndLookupRoundTrip() {
        ContentSource source = source();
        assertThat(sources.findBySourceId(source.sourceId())).isEmpty();
        sources.insert(source);
        assertThat(sources.findBySourceId(source.sourceId())).contains(source);
    }

    @Test
    void provenanceUpsertRoundTripsNullableFieldsAndUpdatesOnlyMatchingResource() {
        ContentSource source = source();
        sources.insert(source);
        UUID id = UUID.randomUUID();
        ContentProvenance initial = new ContentProvenance("QUIZ", id, source.sourceId(), "item-1", HASH,
                null, null, false, "[]", null, null, null);
        ContentProvenance otherType = new ContentProvenance("LESSON", id, source.sourceId(), "item-2", HASH,
                null, null, false, "[]", null, null, null);
        assertThat(provenance.findByResource("QUIZ", id)).isEmpty();
        provenance.upsert(initial);
        provenance.upsert(otherType);
        assertThat(provenance.findByResource("QUIZ", id)).contains(initial);

        ContentSource replacement = source();
        sources.insert(replacement);
        ContentProvenance updated = new ContentProvenance("QUIZ", id, replacement.sourceId(), "item-3",
                "b".repeat(64), "MIT", "Resource credit", true, "[{\"id\": \"shuffle\"}]",
                NOW, UUID.randomUUID(), NOW.plusHours(1));
        provenance.upsert(updated);
        ContentProvenance expectedQuiz = new ContentProvenance("QUIZ", id, replacement.sourceId(), "item-3",
                "b".repeat(64), "MIT", "Resource credit", true, "[{\"id\": \"shuffle\"}]",
                NOW, null, null);
        assertThat(provenance.findByResource("QUIZ", id)).contains(expectedQuiz);
        assertThat(provenance.findByResource("LESSON", id)).contains(otherType);
    }

    @Test
    void rejectsDuplicateResourcePair() {
        ContentSource source = source();
        sources.insert(source);
        UUID id = UUID.randomUUID();
        insertProvenance(id, source.sourceId());
        assertSqlState(() -> insertProvenance(id, source.sourceId()), "23505");
    }

    @Test
    void rejectsUnknownSource() {
        assertSqlState(() -> insertProvenance(UUID.randomUUID(), "missing-source"), "23503");
    }

    @Test
    void rejectsNullInEveryRequiredColumn() {
        ContentSource source = source();
        sources.insert(source);
        UUID id = UUID.randomUUID();
        insertProvenance(id, source.sourceId());

        for (String column : List.of("source_id", "name", "kind", "url", "revision", "retrieved_at",
                "license_spdx", "license_text_sha256", "attribution", "approval_ref", "approved_at")) {
            assertSqlState(() -> jdbc.update(
                    "UPDATE content_sources SET " + column + " = NULL WHERE source_id = ?", source.sourceId()), "23502");
        }
        for (String column : List.of("resource_type", "resource_id", "source_id", "source_item_id",
                "content_hash", "third_party", "transforms")) {
            assertSqlState(() -> jdbc.update(
                    "UPDATE content_provenance SET " + column + " = NULL WHERE resource_type = 'QUIZ' AND resource_id = ?",
                    id), "23502");
        }
        assertThat(jdbc.queryForObject("""
                SELECT pg_typeof(transforms)::text FROM content_provenance WHERE resource_id = ?
                """, String.class, id)).isEqualTo("jsonb");
    }

    private static ContentSource source() {
        return new ContentSource("test-" + UUID.randomUUID(), "Example source", "licensed",
                "https://example.test/content", "rev-1", NOW, "MIT", HASH, "Source credit", "approval-1", NOW);
    }

    private static void insertProvenance(UUID id, String sourceId) {
        jdbc.update("""
                INSERT INTO content_provenance
                    (resource_type, resource_id, source_id, source_item_id, content_hash, third_party, transforms)
                VALUES ('QUIZ', ?, ?, 'item-1', ?, false, '[]')
                """, id, sourceId, HASH);
    }

    private static void assertSqlState(Runnable write, String state) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .rootCause().extracting(error -> ((SQLException) error).getSQLState()).isEqualTo(state);
    }
}
