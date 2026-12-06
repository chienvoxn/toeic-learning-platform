package com.toeic.content.provenance.data;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.data.persistence.ContentProvenance;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.core.ThirdPartyPolicy;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import java.time.OffsetDateTime;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class SourceMetadataPolicyIT {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2020-06-01T00:00:00Z");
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

    private static final OffsetDateTime RETRIEVED = OffsetDateTime.parse("2020-05-01T10:00:00+07:00");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void writesAllMetadataAndRetainsIndependentApprovalTime() {
        String id = sourceId();
        sync(fixture(id));

        assertThat(row(id)).containsEntry("metadata_recorded", true)
                .containsEntry("name", "Fixture name")
                .containsEntry("url", "https://example.test/fixture")
                .containsEntry("attribution_text", "Fixture credit");
        var source = sources.findBySourceId(id + "@1").orElseThrow();
        assertThat(source.retrievedAt()).isEqualTo(RETRIEVED);
        assertThat(source.approvedAt()).isEqualTo(NOW);
    }

    @Test
    void incompleteSyntheticMetadataWritesNullWithoutPlaceholders() {
        String id = sourceId();
        syncService.sync(new SourceApprovalRegistry(List.of(legacy(id))));
        var source = sources.findBySourceId(id + "@1").orElseThrow();
        assertThat(source.name()).isNull();
        assertThat(source.url()).isNull();
        assertThat(source.retrievedAt()).isNull();
        assertThat(row(id)).containsEntry("metadata_recorded", false)
                .containsEntry("attribution_text", null);

        String partial = sourceId();
        var entry = fixture(partial);
        entry.remove("url");
        sync(entry);
        assertThat(row(partial)).containsEntry("metadata_recorded", false)
                .containsEntry("name", null).containsEntry("url", null)
                .containsEntry("retrieved_at", null).containsEntry("attribution_text", null);
    }

    @Test
    void changesLabelsInPlaceAndKeepsReviewAndVersionInputs() {
        String id = sourceId();
        sync(fixture(id));
        UUID quiz = UUID.randomUUID();
        var reviewed = new ContentProvenance("QUIZ", quiz, id + "@1", "fixture", HASH,
                "CC-BY-4.0", "REQUIRED", false, "[]", null, UUID.randomUUID(), NOW);
        provenance.upsert(reviewed);
        var before = provenance.findQuizProvenance(quiz).orElseThrow();

        var edit = fixture(id);
        edit.put("name", "Corrected name");
        edit.put("url", "http://example.test/corrected");
        edit.put("retrievedAt", RETRIEVED.minusDays(1).toString());
        sync(edit);

        assertThat(row(id)).containsEntry("name", "Corrected name")
                .containsEntry("url", "http://example.test/corrected");
        assertThat(sources.findBySourceId(id + "@1").orElseThrow().retrievedAt())
                .isEqualTo(RETRIEVED.minusDays(1));
        assertThat(provenance.findByResource("QUIZ", quiz)).contains(reviewed);
        var after = provenance.findQuizProvenance(quiz).orElseThrow();
        assertThat(after.provenanceSourceId()).isEqualTo(before.provenanceSourceId());
        assertThat(after.contentHash()).isEqualTo(before.contentHash());
    }

    @ParameterizedTest
    @CsvSource({
            "kind,DATASET",
            "licenseSpdx,CC0-1.0",
            "licenseTextSha256,bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            "attributionRequired,false",
            "attributionText,Changed credit",
            "approvalRef,CHANGED-REF",
            "approvedAt,2020-06-02T00:00:00Z"
    })
    void rejectsEachImmutableChangeButSyncsOtherEntries(String field, String change) {
        String id = sourceId();
        String other = sourceId();
        sync(fixture(id));
        var original = row(id);
        var edited = fixture(id);
        if (field.equals("attributionRequired")) {
            edited.put(field, Boolean.parseBoolean(change));
        } else {
            edited.put(field, change);
        }
        edited.put("name", "Must not update");
        sync(edited, fixture(other));

        assertThat(row(id)).isEqualTo(original);
        assertThat(row(other)).containsEntry("metadata_recorded", true);
    }

    @Test
    void rejectsImmutableChangeEvenWithLegacyRegistryFormat() {
        String id = sourceId();
        var entry = legacy(id);
        syncService.sync(new SourceApprovalRegistry(List.of(entry)));
        var before = row(id);
        var changed = new SourceApprovalEntry(id, "1", SourceKind.SYNTHETIC_TEST,
                "CC0-1.0", HASH, true, Set.of(ResourceKind.EXAM), ThirdPartyPolicy.DENY, "APR-FIXTURE", NOW);
        syncService.sync(new SourceApprovalRegistry(List.of(changed)));
        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void newRevisionKeepsOldRevision() {
        String id = sourceId();
        sync(fixture(id));
        var before = row(id);
        var newRevision = fixture(id);
        newRevision.put("revision", "2");
        newRevision.put("attributionText", "Credit for revision 2");
        sync(newRevision);
        assertThat(row(id)).isEqualTo(before);
        assertThat(sources.findBySourceId(id + "@2")).isPresent();
    }

    @Test
    void legacySnapshotCanBeRecordedOnceAndCannotBeDowngradedOrChangeCredit() {
        String id = sourceId();
        syncService.sync(new SourceApprovalRegistry(List.of(legacy(id))));
        var changedApproval = fixture(id);
        changedApproval.put("approvalRef", "CHANGED-REF");
        sync(changedApproval);
        assertThat(row(id)).containsEntry("metadata_recorded", false)
                .containsEntry("approval_ref", "APR-FIXTURE");

        sync(fixture(id));
        var recorded = row(id);
        assertThat(recorded).containsEntry("metadata_recorded", true)
                .containsEntry("attribution_text", "Fixture credit");
        var changedCredit = fixture(id);
        changedCredit.put("attributionText", "Changed credit");
        sync(changedCredit);
        syncService.sync(new SourceApprovalRegistry(List.of(legacy(id))));
        assertThat(row(id)).isEqualTo(recorded);
    }

    @Test
    void concurrentLegacyUpgradesNeverOverwriteTheFirstRecordedCredit() throws Exception {
        String id = sourceId();
        syncService.sync(new SourceApprovalRegistry(List.of(legacy(id))));
        var first = fixture(id);
        first.put("attributionText", "First credit");
        first.put("name", "First name");
        var second = fixture(id);
        second.put("attributionText", "Second credit");
        second.put("name", "Second name");
        var ready = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                sync(first);
                return null;
            });
            var b = threads.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                sync(second);
                return null;
            });
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
        var snapshot = row(id);
        assertThat(snapshot).containsEntry("metadata_recorded", true);
        assertThat(snapshot.get("attribution_text")).isIn("First credit", "Second credit");
        if (snapshot.get("attribution_text").equals("First credit")) {
            sync(second);
        } else {
            sync(first);
        }
        assertThat(row(id)).isEqualTo(snapshot);
    }

    private static String sourceId() {
        return "fictional-" + UUID.randomUUID();
    }

    private Map<String, Object> row(String id) {
        return jdbc.queryForMap("SELECT * FROM content_sources WHERE source_id = ?", id + "@1");
    }

    private SourceApprovalEntry legacy(String id) {
        return new SourceApprovalEntry(id, "1", SourceKind.SYNTHETIC_TEST,
                "CC-BY-4.0", HASH, true, Set.of(ResourceKind.EXAM), ThirdPartyPolicy.DENY, "APR-FIXTURE", NOW);
    }

    private ObjectNode fixture(String id) {
        var entry = JSON.createObjectNode();
        entry.put("sourceId", id);
        entry.put("revision", "1");
        entry.put("kind", "SYNTHETIC_TEST");
        entry.put("licenseSpdx", "CC-BY-4.0");
        entry.put("licenseTextSha256", HASH);
        entry.put("attributionRequired", true);
        entry.putArray("allowedResourceKinds").add("EXAM");
        entry.put("thirdPartyPolicy", "DENY");
        entry.put("approvalRef", "APR-FIXTURE");
        entry.put("approvedAt", NOW.toString());
        entry.put("name", "Fixture name");
        entry.put("url", "https://example.test/fixture");
        entry.put("retrievedAt", RETRIEVED.toString());
        entry.put("attributionText", "Fixture credit");
        return entry;
    }

    private void sync(ObjectNode... entries) {
        var json = JSON.createObjectNode();
        var array = json.putArray("entries");
        for (var entry : entries) {
            array.add(entry);
        }
        syncService.sync(new SourceApprovalRegistryLoader().load(
                new ByteArrayInputStream(json.toString().getBytes(StandardCharsets.UTF_8))));
    }
}
