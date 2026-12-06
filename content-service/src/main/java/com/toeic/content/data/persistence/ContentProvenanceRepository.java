package com.toeic.content.data.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ContentProvenanceRepository {
    private static final int BATCH_SIZE = 1000;

    public record QuizProvenanceRecord(
            UUID resourceId,
            String provenanceSourceId,
            String contentHash,
            OffsetDateTime reviewedAt,
            String joinedSourceId,
            String revision,
            String kind,
            String licenseSpdx,
            String licenseTextSha256,
            String attribution,
            OffsetDateTime approvedAt,
            String name,
            String url,
            OffsetDateTime retrievedAt,
            String attributionText,
            boolean metadataRecorded
    ) {}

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
                        reviewed_by = CASE
                            WHEN content_provenance.resource_type = 'QUIZ' THEN
                                CASE
                                    WHEN content_provenance.source_id IS NOT DISTINCT FROM EXCLUDED.source_id
                                     AND content_provenance.content_hash IS NOT DISTINCT FROM EXCLUDED.content_hash
                                    THEN content_provenance.reviewed_by
                                    ELSE NULL
                                END
                            ELSE EXCLUDED.reviewed_by
                        END,
                        reviewed_at = CASE
                            WHEN content_provenance.resource_type = 'QUIZ' THEN
                                CASE
                                    WHEN content_provenance.source_id IS NOT DISTINCT FROM EXCLUDED.source_id
                                     AND content_provenance.content_hash IS NOT DISTINCT FROM EXCLUDED.content_hash
                                    THEN content_provenance.reviewed_at
                                    ELSE NULL
                                END
                            ELSE EXCLUDED.reviewed_at
                        END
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

    public Optional<QuizProvenanceRecord> findQuizProvenance(UUID quizId) {
        return Optional.ofNullable(findQuizProvenanceByIds(List.of(quizId)).get(quizId));
    }

    public Map<UUID, QuizProvenanceRecord> findQuizProvenanceByIds(List<UUID> quizIds) {
        if (quizIds == null || quizIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, QuizProvenanceRecord> result = new HashMap<>();
        for (int start = 0; start < quizIds.size(); start += BATCH_SIZE) {
            List<UUID> batch = quizIds.subList(start, Math.min(start + BATCH_SIZE, quizIds.size()));
            String placeholders = String.join(", ", Collections.nCopies(batch.size(), "?"));
            String sql = """
                    SELECT p.resource_id, p.source_id AS prov_source_id, p.content_hash, p.reviewed_at,
                           s.source_id AS src_source_id, s.revision, s.kind, s.license_spdx,
                           s.license_text_sha256, s.attribution, s.approved_at, s.name, s.url,
                           s.retrieved_at, s.attribution_text, s.metadata_recorded
                    FROM content_provenance p
                    LEFT JOIN content_sources s ON s.source_id = p.source_id
                    WHERE p.resource_type = 'QUIZ' AND p.resource_id IN (%s)
                    """.formatted(placeholders);
            jdbc.query(sql, (rs, rowNum) -> {
                QuizProvenanceRecord record = mapQuizProvenance(rs);
                result.put(record.resourceId(), record);
                return record;
            }, batch.toArray());
        }
        return result;
    }

    public int markReviewedIfUnreviewed(UUID quizId, UUID reviewedBy) {
        return jdbc.update("""
                UPDATE content_provenance
                SET reviewed_by = ?, reviewed_at = clock_timestamp()
                WHERE resource_type = 'QUIZ' AND resource_id = ? AND reviewed_at IS NULL
                """, reviewedBy, quizId);
    }

    private static QuizProvenanceRecord mapQuizProvenance(ResultSet rs) throws SQLException {
        return new QuizProvenanceRecord(
                rs.getObject("resource_id", UUID.class),
                rs.getString("prov_source_id"),
                rs.getString("content_hash"),
                rs.getObject("reviewed_at", OffsetDateTime.class),
                rs.getString("src_source_id"),
                rs.getString("revision"),
                rs.getString("kind"),
                rs.getString("license_spdx"),
                rs.getString("license_text_sha256"),
                rs.getString("attribution"),
                rs.getObject("approved_at", OffsetDateTime.class),
                rs.getString("name"),
                rs.getString("url"),
                rs.getObject("retrieved_at", OffsetDateTime.class),
                rs.getString("attribution_text"),
                rs.getBoolean("metadata_recorded")
        );
    }
}
