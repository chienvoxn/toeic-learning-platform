package com.toeic.content.data.persistence;

import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ContentSourceRepository {
    private static final String INSERT = """
            INSERT INTO content_sources AS stored (
                source_id, name, kind, url, revision, retrieved_at, license_spdx, license_text_sha256,
                attribution, approval_ref, approved_at, attribution_text, metadata_recorded)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;
    private final ObjectProvider<SourceApprovalRegistry> registryProvider;

    public ContentSourceRepository(JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    @Autowired
    public ContentSourceRepository(JdbcTemplate jdbc, ObjectProvider<SourceApprovalRegistry> registryProvider) {
        this.jdbc = jdbc;
        this.registryProvider = registryProvider;
    }

    public void insert(ContentSource value) {
        write(INSERT, value);
    }

    public int upsert(ContentSource value) {
        return write(INSERT + """
                ON CONFLICT (source_id) DO UPDATE SET
                    name = EXCLUDED.name,
                    url = EXCLUDED.url,
                    retrieved_at = EXCLUDED.retrieved_at,
                    attribution_text = EXCLUDED.attribution_text,
                    metadata_recorded = EXCLUDED.metadata_recorded
                WHERE stored.kind = EXCLUDED.kind
                    AND stored.revision = EXCLUDED.revision
                    AND stored.license_spdx = EXCLUDED.license_spdx
                    AND stored.license_text_sha256 = EXCLUDED.license_text_sha256
                    AND stored.attribution = EXCLUDED.attribution
                    AND stored.approval_ref = EXCLUDED.approval_ref
                    AND stored.approved_at = EXCLUDED.approved_at
                    AND (NOT stored.metadata_recorded OR EXCLUDED.metadata_recorded)
                    AND ((NOT stored.metadata_recorded AND EXCLUDED.metadata_recorded
                          AND stored.attribution_text IS NULL)
                        OR stored.attribution_text IS NOT DISTINCT FROM EXCLUDED.attribution_text)
                """, value);
    }

    private int write(String sql, ContentSource value) {
        return jdbc.update(sql, value.sourceId(), value.name(), value.kind(), value.url(), value.revision(),
                value.retrievedAt(), value.licenseSpdx(), value.licenseTextSha256(), value.attribution(),
                value.approvalRef(), value.approvedAt(), value.attributionText(), value.metadataRecorded());
    }

    public Optional<ContentSource> findBySourceId(String sourceId) {
        return find("SELECT * FROM content_sources WHERE source_id = ?", sourceId);
    }

    public Optional<ContentSource> lockBySourceId(String sourceId) {
        SourceApprovalRegistry registry = registryProvider != null ? registryProvider.getIfAvailable() : null;
        if (registry == null) {
            return find("SELECT * FROM content_sources WHERE source_id = ? FOR SHARE", sourceId);
        }
        return registry.findByCompositeSourceId(sourceId).flatMap(this::lockMatchingRevision);
    }

    private Optional<ContentSource> lockMatchingRevision(SourceApprovalEntry entry) {
        // Compare the committed revision under the lock used by import, including when startup sync rejected it.
        boolean recorded = entry.hasCompleteMetadata();
        return find("""
                SELECT * FROM content_sources
                WHERE source_id = ? AND revision = ? AND kind = ? AND license_spdx = ?
                    AND license_text_sha256 = ? AND attribution = ? AND approval_ref = ? AND approved_at = ?
                    AND metadata_recorded = ? AND attribution_text IS NOT DISTINCT FROM ?
                FOR SHARE
                """, entry.compositeSourceId(), entry.revision(), entry.kind().name(), entry.licenseSpdx(),
                entry.licenseTextSha256(), entry.attributionRequired() ? "REQUIRED" : "NONE",
                entry.approvalRef(), entry.approvedAt(), recorded, recorded ? entry.attributionText() : null);
    }

    private Optional<ContentSource> find(String sql, Object... args) {
        return jdbc.query(sql,
                (rs, row) -> new ContentSource(
                        rs.getString("source_id"),
                        rs.getString("name"),
                        rs.getString("kind"),
                        rs.getString("url"),
                        rs.getString("revision"),
                        rs.getObject("retrieved_at", OffsetDateTime.class),
                        rs.getString("license_spdx"),
                        rs.getString("license_text_sha256"),
                        rs.getString("attribution"),
                        rs.getString("approval_ref"),
                        rs.getObject("approved_at", OffsetDateTime.class),
                        rs.getString("attribution_text"),
                        rs.getBoolean("metadata_recorded")),
                args).stream().findFirst();
    }
}
