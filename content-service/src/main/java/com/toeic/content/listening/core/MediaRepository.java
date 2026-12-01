package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.toeic.content.listening.core.MediaQuota.Account;
import com.toeic.content.listening.core.MediaRecord.Status;

public interface MediaRepository {
    record StorageUsage(long allocatedBytes, long pendingBytes, long backlogCount, long backlogBytes) {}

    Account account(UUID userId);
    Account lockAccount(UUID userId, Instant now);
    Account upsertQuotaOverrides(UUID userId, boolean setMaxVideos, Integer maxVideos,
                                 boolean setMaxFileBytes, Long maxFileBytes,
                                 boolean setMaxTotalBytes, Long maxTotalBytes, Instant now);
    void adjust(UUID userId, int videos, long bytes, Instant now);
    void lockCapacity();
    StorageUsage storageUsage(int purgeMaxAttempts);
    void insert(MediaRecord media);
    Optional<MediaRecord> find(UUID id, boolean lock);
    List<MediaRecord> findOwned(UUID owner, long offset, int size);
    long countOwned(UUID owner);

    boolean begin(UUID id, Instant now);
    boolean heartbeat(UUID id, Instant now);
    void reset(UUID id, Instant now);
    boolean finish(UUID id, long bytes, String sha256, boolean faststart, Instant now);
    boolean terminate(UUID id, Status expected, Status terminal, String reason, Instant now, Instant cutoff);
    List<UUID> sweepCandidates(Instant now, Instant staleBefore, Instant readyBefore);
    List<UUID> purgeCandidates();
    void recordPurge(UUID id, Instant now, boolean success);
    boolean hasStorageKey(String key);
}
