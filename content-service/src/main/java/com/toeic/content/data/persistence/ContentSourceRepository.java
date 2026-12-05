package com.toeic.content.data.persistence;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ContentSourceRepository {
    private final JdbcTemplate jdbc;

    public ContentSourceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(ContentSource value) {
        jdbc.update("""
                    INSERT INTO content_sources (
                        source_id, name, kind, url, revision,
                        retrieved_at, license_spdx, license_text_sha256, attribution, approval_ref,
                        approved_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                value.sourceId(),
                value.name(),
                value.kind(),
                value.url(),
                value.revision(),
                value.retrievedAt(),
                value.licenseSpdx(),
                value.licenseTextSha256(),
                value.attribution(),
                value.approvalRef(),
                value.approvedAt());
    }

    public void upsert(ContentSource value) {
        jdbc.update("""
                    INSERT INTO content_sources (
                        source_id, name, kind, url, revision,
                        retrieved_at, license_spdx, license_text_sha256, attribution, approval_ref,
                        approved_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (source_id) DO UPDATE SET
                        name = EXCLUDED.name,
                        kind = EXCLUDED.kind,
                        url = EXCLUDED.url,
                        revision = EXCLUDED.revision,
                        retrieved_at = EXCLUDED.retrieved_at,
                        license_spdx = EXCLUDED.license_spdx,
                        license_text_sha256 = EXCLUDED.license_text_sha256,
                        attribution = EXCLUDED.attribution,
                        approval_ref = EXCLUDED.approval_ref,
                        approved_at = EXCLUDED.approved_at
                """,
                value.sourceId(),
                value.name(),
                value.kind(),
                value.url(),
                value.revision(),
                value.retrievedAt(),
                value.licenseSpdx(),
                value.licenseTextSha256(),
                value.attribution(),
                value.approvalRef(),
                value.approvedAt());
    }

    public Optional<ContentSource> findBySourceId(String sourceId) {
        return find("SELECT * FROM content_sources WHERE source_id = ?", sourceId);
    }

    public Optional<ContentSource> lockBySourceId(String sourceId) {
        return find("SELECT * FROM content_sources WHERE source_id = ? FOR SHARE", sourceId);
    }

    private Optional<ContentSource> find(String sql, String sourceId) {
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
                        rs.getObject("approved_at", OffsetDateTime.class)),
                sourceId).stream().findFirst();
    }
}
