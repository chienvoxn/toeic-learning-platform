package com.toeic.content.listening.data;

import com.toeic.content.listening.core.MediaRecord;
import com.toeic.content.listening.core.MediaRecord.Status;
import com.toeic.content.listening.core.MediaRepository;
import com.toeic.content.listening.core.MediaQuota.Account;
import com.toeic.content.listening.core.MediaQuota.Usage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcMediaRepository implements MediaRepository {
    private static final long CAPACITY_LOCK = 0x544f4549434c4dL;
    private static final String CHARGED = "('RESERVED', 'UPLOADING', 'READY')";
    private static final String OWNED_CHARGED = " FROM listening_media WHERE owner_user_id = ? AND status IN " + CHARGED;
    private static final String USAGE_SELECT = "SELECT * FROM listening_user_usage WHERE user_id = ?";
    private final JdbcTemplate jdbc;

    public JdbcMediaRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Account account(UUID userId) {
        return jdbc.query(USAGE_SELECT, JdbcMediaRepository::account, userId).stream().findFirst()
                .orElse(Account.EMPTY);
    }

    @Override
    public Account lockAccount(UUID userId, Instant now) {
        jdbc.update("""
                INSERT INTO listening_user_usage (user_id, updated_at)
                VALUES (?, ?) ON CONFLICT (user_id) DO NOTHING
                """, userId, timestamp(now));
        return jdbc.queryForObject(USAGE_SELECT + " FOR UPDATE", JdbcMediaRepository::account, userId);
    }

    @Override
    public Account upsertQuotaOverrides(UUID userId, boolean setMaxVideos, Integer maxVideos,
                                        boolean setMaxFileBytes, Long maxFileBytes,
                                        boolean setMaxTotalBytes, Long maxTotalBytes, Instant now) {
        jdbc.update("""
                INSERT INTO listening_user_usage
                    (user_id, max_videos_override, max_file_bytes_override, max_total_bytes_override, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET
                    max_videos_override = CASE WHEN ? THEN EXCLUDED.max_videos_override ELSE listening_user_usage.max_videos_override END,
                    max_file_bytes_override = CASE WHEN ? THEN EXCLUDED.max_file_bytes_override ELSE listening_user_usage.max_file_bytes_override END,
                    max_total_bytes_override = CASE WHEN ? THEN EXCLUDED.max_total_bytes_override ELSE listening_user_usage.max_total_bytes_override END,
                    updated_at = EXCLUDED.updated_at
                """,
                userId,
                setMaxVideos ? maxVideos : null,
                setMaxFileBytes ? maxFileBytes : null,
                setMaxTotalBytes ? maxTotalBytes : null,
                timestamp(now),
                setMaxVideos,
                setMaxFileBytes,
                setMaxTotalBytes);
        return account(userId);
    }

    @Override
    public void adjust(UUID userId, int videos, long bytes, Instant now) {
        int updated = jdbc.update("""
                UPDATE listening_user_usage SET video_count = video_count + ?, used_bytes = used_bytes + ?,
                updated_at = ? WHERE user_id = ?
                """, videos, bytes, timestamp(now), userId);
        if (updated != 1) {
            throw new IllegalStateException("Media usage row is missing");
        }
    }

    @Override
    public void lockCapacity() {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", result -> { }, CAPACITY_LOCK);
    }

    @Override
    public StorageUsage storageUsage(int purgeMaxAttempts) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(bytes), 0) AS allocated,
                       COALESCE(SUM(bytes) FILTER (WHERE pending), 0) AS pending_bytes,
                       COUNT(*) FILTER (WHERE failed) AS backlog,
                       COALESCE(SUM(bytes) FILTER (WHERE failed), 0) AS backlog_bytes
                FROM (
                    SELECT COALESCE(size_bytes, declared_size_bytes) AS bytes,
                           status IN ('RESERVED', 'UPLOADING') AS pending,
                           (status IN ('REJECTED', 'EXPIRED', 'DELETED') AND purge_attempts >= ?) AS failed
                    FROM listening_media WHERE purged_at IS NULL
                ) media
                """, (rs, row) -> new StorageUsage(rs.getLong("allocated"), rs.getLong("pending_bytes"),
                rs.getLong("backlog"), rs.getLong("backlog_bytes")), purgeMaxAttempts);
    }

    @Override
    public void insert(MediaRecord media) {
        jdbc.update("""
                INSERT INTO listening_media (media_id, owner_user_id, status, declared_size_bytes,
                    original_name, storage_key, created_at, updated_at, expires_at)
                VALUES (?, ?, 'RESERVED', ?, ?, ?, ?, ?, ?)
                """, media.id(), media.owner(), media.declaredBytes(), media.originalName(), media.storageKey(),
                timestamp(media.createdAt()), timestamp(media.updatedAt()), timestamp(media.expiresAt()));
    }

    @Override
    public Optional<MediaRecord> find(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM listening_media WHERE media_id = ?" + (lock ? " FOR UPDATE" : ""),
                JdbcMediaRepository::media, id).stream().findFirst();
    }

    @Override
    public List<MediaRecord> findOwned(UUID owner, long offset, int size) {
        return jdbc.query("SELECT *" + OWNED_CHARGED + " ORDER BY created_at DESC, media_id DESC LIMIT ? OFFSET ?",
                JdbcMediaRepository::media, owner, size, offset);
    }

    @Override
    public long countOwned(UUID owner) {
        return jdbc.queryForObject("SELECT count(*)" + OWNED_CHARGED, Long.class, owner);
    }

    @Override
    public boolean begin(UUID id, Instant now) {
        return jdbc.update("""
                UPDATE listening_media SET status = 'UPLOADING', updated_at = ?, heartbeat_at = ?
                WHERE media_id = ? AND status = 'RESERVED' AND expires_at > ?
                """, timestamp(now), timestamp(now), id, timestamp(now)) == 1;
    }

    @Override
    public boolean heartbeat(UUID id, Instant now) {
        return jdbc.update("""
                UPDATE listening_media SET heartbeat_at = ?, updated_at = ?
                WHERE media_id = ? AND status = 'UPLOADING'
                """, timestamp(now), timestamp(now), id) == 1;
    }

    @Override
    public void reset(UUID id, Instant now) {
        jdbc.update("""
                UPDATE listening_media SET status = 'RESERVED', updated_at = ?, heartbeat_at = NULL
                WHERE media_id = ? AND status = 'UPLOADING'
                """, timestamp(now), id);
    }

    @Override
    public boolean finish(UUID id, long bytes, String sha256, boolean faststart, Instant now) {
        return jdbc.update("""
                UPDATE listening_media SET status = 'READY', size_bytes = ?, sha256 = ?, faststart = ?,
                    updated_at = ?, heartbeat_at = NULL WHERE media_id = ? AND status = 'UPLOADING'
                """, bytes, sha256, faststart, timestamp(now), id) == 1;
    }

    @Override
    public boolean terminate(UUID id, Status expected, Status terminal, String reason, Instant now, Instant cutoff) {
        String predicate = cutoff == null ? "" : switch (expected) {
            case RESERVED -> " AND expires_at <= ?";
            case UPLOADING -> " AND heartbeat_at < ?";
            case READY -> " AND updated_at < ?";
            default -> throw new IllegalArgumentException("Expected a charged status");
        };
        Instant deletedAt = terminal == Status.DELETED ? now : null;
        String query = """
                UPDATE listening_media SET status = ?, updated_at = ?, deleted_at = ?, reject_reason = ?
                WHERE media_id = ? AND status = ? AND status IN
                """ + CHARGED + predicate;
        Object[] arguments = cutoff == null
                ? new Object[]{terminal.name(), timestamp(now), timestamp(deletedAt), reason, id, expected.name()}
                : new Object[]{terminal.name(), timestamp(now), timestamp(deletedAt), reason, id, expected.name(),
                        timestamp(cutoff)};
        return jdbc.update(query, arguments) == 1;
    }

    @Override
    public List<UUID> sweepCandidates(Instant now, Instant staleBefore, Instant readyBefore) {
        return jdbc.queryForList("""
                SELECT media_id FROM listening_media
                WHERE (status = 'RESERVED' AND expires_at <= ?)
                   OR (status = 'UPLOADING' AND heartbeat_at < ?)
                   OR (status = 'READY' AND updated_at < ?)
                """, UUID.class, timestamp(now), timestamp(staleBefore), timestamp(readyBefore));
    }

    @Override
    public List<UUID> purgeCandidates() {
        return jdbc.queryForList("""
                SELECT media_id FROM listening_media
                WHERE purged_at IS NULL AND status IN ('REJECTED', 'EXPIRED', 'DELETED')
                """, UUID.class);
    }

    @Override
    public void recordPurge(UUID id, Instant now, boolean success) {
        if (success) {
            jdbc.update("UPDATE listening_media SET purged_at = ?, purge_error = NULL WHERE media_id = ?",
                    timestamp(now), id);
        } else {
            jdbc.update("""
                    UPDATE listening_media SET purge_attempts = LEAST(purge_attempts::bigint + 1, 2147483647),
                        purge_error = 'DELETE_FAILED' WHERE media_id = ?
                    """, id);
        }
    }

    @Override
    public boolean hasStorageKey(String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM listening_media WHERE storage_key = ?)", Boolean.class, key));
    }

    private static Account account(ResultSet rs, int row) throws SQLException {
        return new Account(new Usage(rs.getInt("video_count"), rs.getLong("used_bytes")),
                rs.getObject("max_videos_override", Integer.class),
                rs.getObject("max_file_bytes_override", Long.class),
                rs.getObject("max_total_bytes_override", Long.class));
    }

    private static MediaRecord media(ResultSet rs, int row) throws SQLException {
        return new MediaRecord(rs.getObject("media_id", UUID.class), rs.getObject("owner_user_id", UUID.class),
                Status.valueOf(rs.getString("status")), rs.getLong("declared_size_bytes"),
                rs.getObject("size_bytes", Long.class), rs.getString("sha256"), rs.getString("original_name"),
                rs.getString("storage_key"), rs.getObject("faststart", Boolean.class), rs.getString("reject_reason"),
                instant(rs, "created_at"), instant(rs, "updated_at"), instant(rs, "expires_at"),
                instant(rs, "purged_at"));
    }

    private static Instant instant(ResultSet rs, String field) throws SQLException {
        OffsetDateTime value = rs.getObject(field, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }
}
