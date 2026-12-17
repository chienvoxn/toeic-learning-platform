package com.toeic.content.exam.data;

import com.toeic.content.exam.core.ExamBlueprint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class ExamStore {
    private static final String ACTIVE = """
            FROM exam_set s JOIN exam_revision r ON r.id = s.published_revision_id
            """;
    private final JdbcClient db;
    private final JsonMapper json;

    public ExamStore(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    public record SetRow(UUID id, UUID owner, UUID active) {}
    public record Revision(UUID id, int number, String state, String hash) {}
    public record Catalog(UUID testId, String slug, String title, String tier, int revision,
                          String requiredPlan, int totalQuestions, int suggestedMinutes, List<ExamBlueprint.Part> parts) {}
    public record Publication(UUID revisionId, Catalog catalog) {}
    public record Asset(UUID mediaId, String sha256, String state, String contentType) {}
    public record Media(String contentType, byte[] payload) {}
    private record Section(UUID id, int part) {}
    private record Group(UUID id, int position, String kind) {}
    public record Snapshot(UUID testId, String slug, String title, String tier, int revision,
                           String requiredPlan, int totalQuestions, int suggestedMinutes,
                           List<ExamBlueprint.Part> parts, UUID revisionId, List<SnapshotSection> sections) {}
    public record SnapshotSection(int part, List<SnapshotGroup> groups) {}
    public record SnapshotGroup(UUID id, int position, String kind, List<Document> documents, List<Question> questions) {}
    public record Document(UUID id, int position, String kind, String body, String altText, MediaRef media) {}
    public record MediaRef(UUID mediaId, String contentType) {}
    public record Question(UUID id, int examPosition, String prompt, JsonNode choices, String correct, String explanation) {}

    public void createSet(UUID proposedId, String slug, UUID owner) {
        db.sql("INSERT INTO exam_set(id, slug, owner_id) VALUES (?, ?, ?) ON CONFLICT (slug) DO NOTHING")
                .params(proposedId, slug, owner).update();
    }

    public Optional<SetRow> findSet(String slug, boolean lock) {
        String sql = "SELECT id, owner_id, published_revision_id FROM exam_set WHERE slug = ?";
        return db.sql(lock ? sql + " FOR UPDATE" : sql).param(slug).query((rs, row) ->
                new SetRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class))).optional();
    }

    public Optional<SetRow> lockSet(UUID id) {
        return db.sql("SELECT id, owner_id, published_revision_id FROM exam_set WHERE id = ? FOR UPDATE")
                .param(id).query((rs, row) -> new SetRow(id, rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class))).optional();
    }

    public Optional<Revision> revision(UUID set, int number) {
        return db.sql("SELECT id, revision, state, manifest_hash FROM exam_revision WHERE set_id = ? AND revision = ?")
                .params(set, number).query((rs, row) -> new Revision(rs.getObject(1, UUID.class),
                        rs.getInt(2), rs.getString(3), rs.getString(4))).optional();
    }

    public int latest(UUID set) {
        return db.sql("SELECT COALESCE(MAX(revision), 0) FROM exam_revision WHERE set_id = ?")
                .param(set).query(Integer.class).single();
    }

    public void stage(UUID revision, UUID set, int number, String hash, JsonNode manifest,
                      Map<String, ExamBlueprint.Asset> assets) {
        db.sql("""
                INSERT INTO exam_revision(id, set_id, revision, state, title, tier, theme, source, license, manifest_hash)
                VALUES (?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?)
                """).params(revision, set, number, value(manifest, "title"), value(manifest, "tier"),
                value(manifest, "theme"), value(manifest, "source"), value(manifest, "license"), hash).update();
        var mediaIds = new java.util.HashMap<String, UUID>();
        for (var asset : assets.values()) {
            UUID id = UUID.randomUUID();
            mediaIds.put(asset.ref(), id);
            db.sql("INSERT INTO exam_asset(id, revision_id, asset_ref, source, license, sha256) VALUES (?, ?, ?, ?, ?, ?)")
                    .params(id, revision, asset.ref(), asset.source(), asset.license(), asset.sha256()).update();
        }
        for (JsonNode section : manifest.get("sections")) {
            UUID sectionId = UUID.randomUUID();
            db.sql("INSERT INTO exam_section VALUES (?, ?, ?)").params(sectionId, revision, section.get("part").asInt()).update();
            int groupPosition = 0;
            for (JsonNode group : section.get("groups")) {
                UUID groupId = UUID.randomUUID();
                db.sql("INSERT INTO exam_group VALUES (?, ?, ?, ?, ?)")
                        .params(groupId, sectionId, ++groupPosition, value(group, "groupKey"), value(group, "kind")).update();
                stageGroup(revision, groupId, group, mediaIds);
            }
        }
    }

    private void stageGroup(UUID revision, UUID groupId, JsonNode group, Map<String, UUID> mediaIds) {
        int documentPosition = 0;
        for (JsonNode doc : group.get("documents")) {
            db.sql("INSERT INTO exam_document VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)")
                    .params(UUID.randomUUID(), groupId, ++documentPosition, value(doc, "docKey"), value(doc, "kind"),
                            value(doc, "body"), value(doc, "transcript"), doc.has("voices") ? doc.get("voices").toString() : null,
                            value(doc, "imagePrompt"), value(doc, "altText"),
                            mediaIds.get(value(doc, "assetRef"))).update();
        }
        for (JsonNode q : group.get("questions")) {
            db.sql("INSERT INTO exam_question VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)")
                    .params(UUID.randomUUID(), groupId, revision, q.get("examPosition").asInt(), value(q, "prompt"),
                            q.get("choices").toString(), value(q, "correct"), value(q, "explanation")).update();
        }
    }

    public Optional<Asset> asset(UUID revision, String ref) {
        return db.sql("SELECT id, sha256, state, content_type FROM exam_asset WHERE revision_id = ? AND asset_ref = ?")
                .params(revision, ref).query((rs, row) -> new Asset(rs.getObject(1, UUID.class),
                        rs.getString(2), rs.getString(3), rs.getString(4))).optional();
    }

    public void ready(UUID id, String mime, byte[] bytes) {
        db.sql("UPDATE exam_asset SET state = 'READY', content_type = ?, payload = ? WHERE id = ?")
                .params(mime, bytes, id).update();
    }

    public boolean hasPendingMedia(UUID revision) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM exam_asset WHERE revision_id = ? AND state <> 'READY')")
                .param(revision).query(Boolean.class).single();
    }

    public void activate(SetRow set, UUID revision) {
        archive(set);
        db.sql("UPDATE exam_revision SET state = 'PUBLISHED' WHERE id = ?").param(revision).update();
        db.sql("UPDATE exam_set SET published_revision_id = ? WHERE id = ?").params(revision, set.id()).update();
    }

    public void archive(SetRow set) {
        if (set.active() != null) {
            db.sql("UPDATE exam_revision SET state = 'ARCHIVED' WHERE id = ?").param(set.active()).update();
            db.sql("UPDATE exam_set SET published_revision_id = NULL WHERE id = ?").param(set.id()).update();
        }
    }

    public long count() {
        return db.sql("SELECT COUNT(*) " + ACTIVE).query(Long.class).single();
    }

    public List<Catalog> catalog(int size, long offset) {
        return db.sql("SELECT s.id, s.slug, r.title, r.tier, r.revision " + ACTIVE
                + " ORDER BY s.slug LIMIT ? OFFSET ?").params(size, offset).query((rs, row) ->
                catalog(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5))).list();
    }

    public Optional<Publication> active(UUID id) {
        return db.sql("SELECT s.slug, r.title, r.tier, r.revision, r.id " + ACTIVE + " WHERE s.id = ?")
                .param(id).query((rs, row) -> new Publication(rs.getObject(5, UUID.class),
                        catalog(id, rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)))).optional();
    }

    public Snapshot snapshot(Publication publication) {
        UUID revision = publication.revisionId();
        var sections = db.sql("SELECT id, part FROM exam_section WHERE revision_id = ? ORDER BY part")
                .param(revision).query((rs, row) -> new Section(rs.getObject(1, UUID.class), rs.getInt(2))).list();
        var groups = db.sql("""
                SELECT g.id, g.position, g.kind, g.section_id FROM exam_group g
                JOIN exam_section s ON s.id = g.section_id WHERE s.revision_id = ? ORDER BY g.position
                """).param(revision).query((rs, row) -> Map.entry(rs.getObject(4, UUID.class),
                        new Group(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3)))).list();
        var documents = db.sql("""
                SELECT d.id, d.position, d.kind, d.body, d.alt_text, d.media_id, a.content_type, d.group_id
                FROM exam_document d JOIN exam_group g ON g.id = d.group_id
                JOIN exam_section s ON s.id = g.section_id LEFT JOIN exam_asset a ON a.id = d.media_id
                WHERE s.revision_id = ? ORDER BY d.position
                """).param(revision).query((rs, row) -> {
                    UUID mediaId = rs.getObject(6, UUID.class);
                    return Map.entry(rs.getObject(8, UUID.class), new Document(rs.getObject(1, UUID.class),
                            rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            mediaId == null ? null : new MediaRef(mediaId, rs.getString(7))));
                }).list();
        var questions = db.sql("""
                SELECT id, exam_position, prompt, choices, correct_choice, explanation, group_id
                FROM exam_question WHERE revision_id = ? ORDER BY exam_position
                """).param(revision).query((rs, row) -> Map.entry(rs.getObject(7, UUID.class),
                        new Question(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3),
                                json.readTree(rs.getString(4)), rs.getString(5), rs.getString(6)))).list();

        var bySection = index(groups);
        var docsByGroup = index(documents);
        var questionsByGroup = index(questions);
        Catalog c = publication.catalog();
        return new Snapshot(c.testId(), c.slug(), c.title(), c.tier(), c.revision(), c.requiredPlan(),
                c.totalQuestions(), c.suggestedMinutes(), c.parts(), revision, sections.stream().map(section ->
                        new SnapshotSection(section.part(), bySection.getOrDefault(section.id(), List.of()).stream()
                                .map(g -> new SnapshotGroup(g.id(), g.position(), g.kind(),
                                        docsByGroup.getOrDefault(g.id(), List.of()),
                                        questionsByGroup.getOrDefault(g.id(), List.of()))).toList())).toList());
    }

    public Optional<Media> media(UUID id) {
        return db.sql("""
                SELECT a.content_type, a.payload FROM exam_asset a JOIN exam_revision r ON r.id = a.revision_id
                WHERE a.id = ? AND a.state = 'READY' AND r.state IN ('PUBLISHED', 'ARCHIVED')
                """).param(id).query((rs, row) -> new Media(rs.getString(1), rs.getBytes(2))).optional();
    }

    private static <T> Map<UUID, List<T>> index(List<Map.Entry<UUID, T>> rows) {
        return rows.stream().collect(java.util.stream.Collectors.groupingBy(Map.Entry::getKey,
                java.util.stream.Collectors.mapping(Map.Entry::getValue, java.util.stream.Collectors.toList())));
    }

    private static Catalog catalog(UUID id, String slug, String title, String tier, int revision) {
        return new Catalog(id, slug, title, tier, revision, tier, 200, 120, ExamBlueprint.parts());
    }

    private static String value(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }
}
