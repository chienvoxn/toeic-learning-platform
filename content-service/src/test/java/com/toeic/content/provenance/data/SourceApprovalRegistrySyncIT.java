package com.toeic.content.provenance.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.data.persistence.ContentProvenance;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.core.ThirdPartyPolicy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class SourceApprovalRegistrySyncIT {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-03T00:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final String SCHEMA = "registry_sync_" + UUID.randomUUID().toString().replace("-", "");
    private static JdbcTemplate root;
    private static JdbcTemplate jdbc;
    private static ContentSourceRepository sources;
    private static ContentProvenanceRepository provenance;
    private static SourceApprovalRegistrySyncService syncService;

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
        var dataSource = new DriverManagerDataSource(url + "?currentSchema=" + SCHEMA, user, password);
        jdbc = new JdbcTemplate(dataSource);
        sources = new ContentSourceRepository(jdbc);
        provenance = new ContentProvenanceRepository(jdbc);
        syncService = new SourceApprovalRegistrySyncService(
                sources,
                new TransactionTemplate(new DataSourceTransactionManager(dataSource))
        );
    }

    @AfterAll
    static void cleanup() {
        if (root != null) {
            root.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void emptyRegistryWritesNothing() {
        Integer before = jdbc.queryForObject("SELECT COUNT(*) FROM content_sources", Integer.class);
        syncService.sync(SourceApprovalRegistry.empty());
        Integer after = jdbc.queryForObject("SELECT COUNT(*) FROM content_sources", Integer.class);
        assertThat(after).isEqualTo(before);
    }

    @Test
    void syncIsIdempotentAndPreservesOldRevisionAndProvenance() {
        SourceApprovalEntry rev1 = new SourceApprovalEntry(
                "synthetic/sync-src",
                "rev-1",
                SourceKind.DATASET,
                "CC-BY-4.0",
                HASH,
                true,
                Set.of(ResourceKind.EXAM),
                ThirdPartyPolicy.DENY,
                "APR-SYNC-1",
                NOW
        );
        syncService.sync(new SourceApprovalRegistry(List.of(rev1)));
        syncService.sync(new SourceApprovalRegistry(List.of(rev1)));

        assertThat(sources.findBySourceId("synthetic/sync-src@rev-1")).isPresent();

        UUID resourceId = UUID.randomUUID();
        ContentProvenance prov = new ContentProvenance(
                "QUIZ", resourceId, "synthetic/sync-src@rev-1", "item-1", HASH,
                "CC-BY-4.0", "REQUIRED", false, "[]", null, null, null
        );
        provenance.upsert(prov);

        SourceApprovalEntry rev2 = new SourceApprovalEntry(
                "synthetic/sync-src",
                "rev-2",
                SourceKind.DATASET,
                "CC-BY-4.0",
                "b".repeat(64),
                true,
                Set.of(ResourceKind.EXAM),
                ThirdPartyPolicy.DENY,
                "APR-SYNC-2",
                NOW.plusDays(1)
        );
        syncService.sync(new SourceApprovalRegistry(List.of(rev2)));

        assertThat(sources.findBySourceId("synthetic/sync-src@rev-1")).isPresent();
        assertThat(sources.findBySourceId("synthetic/sync-src@rev-2")).isPresent();
        assertThat(provenance.findByResource("QUIZ", resourceId)).contains(prov);
    }

    @Test
    void syncRollsBackAllEntriesWhenSecondEntryFailsInPostgres() {
        SourceApprovalEntry valid = new SourceApprovalEntry(
                "synthetic/rollback-first",
                "rev-1",
                SourceKind.DATASET,
                "CC-BY-4.0",
                HASH,
                true,
                Set.of(ResourceKind.EXAM),
                ThirdPartyPolicy.DENY,
                "APR-OK",
                NOW
        );
        SourceApprovalEntry invalidForPg = new SourceApprovalEntry(
                "synthetic/rollback-second",
                "rev-1",
                SourceKind.DATASET,
                "CC-BY-4.0",
                HASH,
                true,
                Set.of(ResourceKind.EXAM),
                ThirdPartyPolicy.DENY,
                "APR-BAD\u0000NUL",
                NOW
        );

        assertThatThrownBy(() -> syncService.sync(new SourceApprovalRegistry(List.of(valid, invalidForPg))))
                .isInstanceOf(Exception.class);

        assertThat(sources.findBySourceId("synthetic/rollback-first@rev-1")).isEmpty();
        assertThat(sources.findBySourceId("synthetic/rollback-second@rev-1")).isEmpty();
    }
}
