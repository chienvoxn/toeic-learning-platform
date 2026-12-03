package com.toeic.content.data.persistence;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ContentProvenanceRepository {
    private final JdbcTemplate jdbc;

    public ContentProvenanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(ContentProvenance value) {
        jdbc.update("""
                    INSERT INTO content_provenance (
                        resource_type, resource_id, source_id, source_item_id, content_hash,
                        license_spdx, attribution, third_party, transforms, agent_check_at,
                        reviewed_by, reviewed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
                    ON CONFLICT (resource_type, resource_id) DO UPDATE SET
                        source_id = EXCLUDED.source_id,
                        source_item_id = EXCLUDED.source_item_id,
                        content_hash = EXCLUDED.content_hash,
                        license_spdx = EXCLUDED.license_spdx,
                        attribution = EXCLUDED.attribution,
                        third_party = EXCLUDED.third_party,
                        transforms = EXCLUDED.transforms,
                        agent_check_at = EXCLUDED.agent_check_at,
                        reviewed_by = EXCLUDED.reviewed_by,
                        reviewed_at = EXCLUDED.reviewed_at
                """,
                value.resourceType(),
                value.resourceId(),
                value.sourceId(),
                value.sourceItemId(),
                value.contentHash(),
                value.licenseSpdx(),
                value.attribution(),
                value.thirdParty(),
                value.transforms(),
                value.agentCheckAt(),
                value.reviewedBy(),
                value.reviewedAt());
    }

    public Optional<ContentProvenance> findByResource(String resourceType, UUID resourceId) {
        return jdbc.query("SELECT * FROM content_provenance WHERE resource_type = ? AND resource_id = ?",
                (rs, row) -> new ContentProvenance(
                        rs.getString("resource_type"),
                        rs.getObject("resource_id", UUID.class),
                        rs.getString("source_id"),
                        rs.getString("source_item_id"),
                        rs.getString("content_hash"),
                        rs.getString("license_spdx"),
                        rs.getString("attribution"),
                        rs.getBoolean("third_party"),
                        rs.getString("transforms"),
                        rs.getObject("agent_check_at", OffsetDateTime.class),
                        rs.getObject("reviewed_by", UUID.class),
                        rs.getObject("reviewed_at", OffsetDateTime.class)),
                resourceType, resourceId).stream().findFirst();
    }
}
