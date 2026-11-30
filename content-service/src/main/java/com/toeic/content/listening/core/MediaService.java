package com.toeic.content.listening.core;

import static com.toeic.content.listening.core.ListeningException.expired;
import static com.toeic.content.listening.core.ListeningException.notFound;
import static com.toeic.content.listening.core.ListeningException.storageUnavailable;

import com.toeic.content.listening.core.MediaQuota.Account;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaRecord.Status;
import com.toeic.content.listening.core.MediaRepository.StorageUsage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

public final class MediaService {
    private static final Logger LOG = LoggerFactory.getLogger(MediaService.class);
    private static final int PAGE_SIZE = 20;
    private static final Duration UNATTACHED_LIFETIME = Duration.ofHours(24);
    private final MediaRepository repository;
    private final MediaStorage storage;
    private final LessonAccessPort lessons;
    private final MediaSettings settings;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final Mp4Validator validator = new Mp4Validator();

    public MediaService(MediaRepository repository, MediaStorage storage, LessonAccessPort lessons,
                        MediaSettings settings, TransactionOperations transactions, Clock clock) {
        this.repository = repository;
        this.storage = storage;
        this.lessons = lessons;
        this.settings = settings;
        this.transactions = transactions;
        this.clock = clock;
    }

    public record Reservation(MediaRecord media, MediaQuota quota) {}
    public record UploadResult(UUID mediaId, Status status, long sizeBytes, boolean faststart, List<String> warnings) {}
    public record MediaItem(UUID mediaId, Status status, Long sizeBytes, Instant createdAt, UUID attachedLessonId) {}
    public record MediaPage(List<MediaItem> items, long total, int page, int size) {}

    @FunctionalInterface
    public interface UploadBody {
        InputStream open() throws IOException;
    }

    public Reservation reserve(UUID owner, Tier tier, String fileName, long declared, String contentType) {
        if (declared <= 0 || fileName == null || fileName.isBlank() || contentType == null) {
            throw new ListeningException(400, "VALIDATION_FAILED", "Invalid reservation parameters");
        }
        String name = UploadFileName.clean(fileName);
        if (!contentType.equalsIgnoreCase("video/mp4") && !contentType.equalsIgnoreCase("application/octet-stream")) {
            throw new ListeningException(415, "UNSUPPORTED_MEDIA_TYPE", "Only MP4 videos are supported");
        }
        return transactions.execute(transaction -> {
            Account account = repository.lockAccount(owner, clock.instant());
            MediaQuota quota = quota(tier, account);
            quota.check(declared);

            repository.lockCapacity();
            checkStorage(repository.storageUsage(settings.purgeMaxAttempts()), declared);

            Instant now = clock.instant();
            MediaRecord media = new MediaRecord(UUID.randomUUID(), owner, Status.RESERVED, declared, null,
                    null, name, UUID.randomUUID().toString(), null, null, now, now,
                    now.plus(settings.reservationTtl()), null);
            repository.insert(media);
            repository.adjust(owner, 1, declared, now);
            return new Reservation(media, quota.charge(declared));
        });
    }

    private void checkStorage(StorageUsage usage, long declared) {
        if (declared > settings.globalCapBytes() - usage.allocatedBytes()) {
            throw storageFull("GLOBAL_CAP");
        }
        long usable;
        try {
            usable = storage.usableSpace();
        } catch (IOException e) {
            throw storageUnavailable();
        }
        long remaining = usable - usage.pendingBytes();
        if (remaining < settings.minFreeBytes() || declared > remaining - settings.minFreeBytes()) {
            throw storageFull("DISK_FREE");
        }
        if (usage.backlogCount() > settings.purgeBacklogBlock()
                || usage.backlogBytes() > settings.globalCapBytes() / 10) {
            LOG.warn("Listening media reservations blocked by cleanup backlog");
            throw storageFull("CLEANUP_BACKLOG");
        }
    }

    private static ListeningException storageFull(String reason) {
        return new ListeningException(507, "STORAGE_FULL", "Media storage capacity exceeded", Map.of("reason", reason));
    }

    public MediaQuota quota(UUID owner, Tier tier) {
        return quota(tier, repository.account(owner));
    }

    private MediaQuota quota(Tier tier, Account account) {
        return new MediaQuota(tier, account.apply(settings.limits(tier)), account.usage());
    }

    public MediaRecord owned(UUID owner, UUID id) {
        return owned(owner, id, false);
    }

    private MediaRecord owned(UUID owner, UUID id, boolean lock) {
        return repository.find(id, lock).filter(media -> media.owner().equals(owner)).orElseThrow(ListeningException::notFound);
    }

    public MediaPage mine(UUID owner, int page) {
        List<MediaItem> items = repository.findOwned(owner, (long) page * PAGE_SIZE, PAGE_SIZE).stream()
                .map(media -> new MediaItem(media.id(), media.status(), media.sizeBytes(), media.createdAt(),
                        lessons.findLiveLessonByMedia(media.id()).map(LessonAccessPort.AttachedLesson::lessonId)
                                .orElse(null)))
                .toList();
        return new MediaPage(items, repository.countOwned(owner), page, PAGE_SIZE);
    }

    public UploadResult upload(UUID owner, UUID id, long contentLength, UploadBody body) {
        // Open the part while claiming the row so a concurrent purge cannot run before the file exists.
        UploadClaim claim = transactions.execute(transaction -> claim(owner, id, contentLength));
        if (claim.failure() != null) {
            if (claim.purge()) {
                purge(id);
            }
            throw claim.failure();
        }

        try {
            return completeUpload(claim, body);
        } catch (ListeningException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Listening media upload failed for media {}", id);
            try {
                recover(claim.media());
            } catch (RuntimeException recoveryFailure) {
                LOG.warn("Listening media upload recovery failed for media {}", id);
            }
            throw new ListeningException(500, "INTERNAL_ERROR", "Unable to complete upload");
        }
    }

    private UploadResult completeUpload(UploadClaim claim, UploadBody body) {
        MediaRecord media = claim.media();
        UUID id = media.id();
        MessageDigest digest = sha256();
        long bytes;
        boolean faststart;
        try {
            try (OutputStream output = claim.output(); InputStream input = body.open()) {
                bytes = receive(media, input, output, digest);
            }
            try (var file = storage.openTemporary(media.storageKey())) {
                faststart = validator.validate(file);
            }
            String hash = HexFormat.of().formatHex(digest.digest());
            boolean finalized = Boolean.TRUE.equals(transactions.execute(transaction -> finish(media, bytes, hash, faststart)));
            if (!finalized) {
                // Promotion is serialized with purge by the media row lock. A losing upload never publishes a file.
                purge(id);
                throw expired();
            }
        } catch (IOException e) {
            throw recover(media);
        } catch (ListeningException e) {
            if (e.status() == 503) {
                throw recover(media);
            }
            if (e.status() == 400 || e.status() == 415) {
                String reason = e.details() == null ? e.code() : (String) e.details().get("reason");
                if (!Boolean.TRUE.equals(transactions.execute(transaction -> reject(id, reason)))) {
                    throw expired();
                }
                purge(id);
            }
            throw e;
        }
        return new UploadResult(id, Status.READY, bytes, faststart, faststart ? List.of() : List.of("NOT_FASTSTART"));
    }

    private record UploadClaim(MediaRecord media, OutputStream output, ListeningException failure, boolean purge) {}

    private UploadClaim claim(UUID owner, UUID id, long contentLength) {
        MediaRecord media = owned(owner, id, true);
        if (media.status() == Status.UPLOADING) {
            throw new ListeningException(409, "UPLOAD_IN_PROGRESS", "An upload is already in progress");
        }
        if (media.status() != Status.RESERVED) {
            throw finalized(media);
        }
        Instant now = clock.instant();
        if (!media.expiresAt().isAfter(now)) {
            release(media, Status.EXPIRED, null, now, now);
            return new UploadClaim(media, null, expired(), true);
        }
        if (contentLength < 0) {
            throw new ListeningException(411, "LENGTH_REQUIRED", "Content-Length is required");
        }
        if (contentLength != media.declaredBytes()) {
            release(media, Status.REJECTED, "SIZE_MISMATCH", now, null);
            return new UploadClaim(media, null, mismatch(), true);
        }
        if (!repository.begin(id, now)) {
            throw expired();
        }
        try {
            return new UploadClaim(media, storage.openUpload(media.storageKey()), null, false);
        } catch (IOException e) {
            discardUploadAndReset(media, now);
            return new UploadClaim(media, null, storageUnavailable(), false);
        }
    }

    private long receive(MediaRecord media, InputStream input, OutputStream output, MessageDigest digest) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        Instant heartbeatAt = clock.instant().plus(settings.uploadHeartbeat());
        long received = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > media.declaredBytes() - received) {
                throw mismatch();
            }
            output.write(buffer, 0, count);
            digest.update(buffer, 0, count);
            received += count;
            Instant now = clock.instant();
            if (!now.isBefore(heartbeatAt)) {
                if (!Boolean.TRUE.equals(transactions.execute(transaction -> repository.heartbeat(media.id(), now)))) {
                    throw expired();
                }
                heartbeatAt = now.plus(settings.uploadHeartbeat());
            }
        }
        if (received != media.declaredBytes()) {
            throw mismatch();
        }
        return received;
    }

    private boolean finish(MediaRecord original, long bytes, String hash, boolean faststart) {
        var current = repository.find(original.id(), true);
        if (current.isEmpty() || current.get().status() != Status.UPLOADING) {
            return false;
        }
        try {
            storage.promote(original.storageKey());
        } catch (IOException e) {
            throw storageUnavailable();
        }
        Instant now = clock.instant();
        if (!repository.finish(original.id(), bytes, hash, faststart, now)) {
            try {
                storage.purge(original.storageKey());
            } catch (IOException e) {
                LOG.warn("Listening media purge failed after upload lost its claim");
            }
            return false;
        }
        repository.adjust(original.owner(), 0, bytes - original.declaredBytes(), now);
        return true;
    }

    private ListeningException recover(MediaRecord media) {
        boolean reset = Boolean.TRUE.equals(transactions.execute(transaction -> {
            var current = repository.find(media.id(), true);
            if (current.isEmpty() || current.get().status() != Status.UPLOADING) {
                return false;
            }
            // A failed finalization can leave a promoted file. Keep the row locked through cleanup.
            discardUploadAndReset(media, clock.instant());
            return true;
        }));
        return reset ? storageUnavailable() : expired();
    }

    private void discardUploadAndReset(MediaRecord media, Instant now) {
        try {
            storage.purge(media.storageKey());
        } catch (IOException e) {
            LOG.warn("Listening upload file cleanup failed");
        }
        repository.reset(media.id(), now);
    }

    private boolean reject(UUID id, String reason) {
        return repository.find(id, true).filter(media -> media.status() == Status.UPLOADING)
                .map(media -> release(media, Status.REJECTED, reason, clock.instant(), null)).orElse(false);
    }

    public void delete(UUID owner, UUID id) {
        transactions.executeWithoutResult(transaction -> {
            MediaRecord media = owned(owner, id, true);
            if (lessons.findLiveLessonByMedia(id).isPresent()) {
                throw new ListeningException(409, "MEDIA_IN_USE", "Media is attached to a lesson");
            }
            if (!media.status().charged()) {
                return;
            }
            release(media, Status.DELETED, null, clock.instant(), null);
        });
        purge(id);
    }

    private boolean release(MediaRecord media, Status terminal, String reason, Instant now, Instant cutoff) {
        if (!repository.terminate(media.id(), media.status(), terminal, reason, now, cutoff)) {
            return false;
        }
        repository.adjust(media.owner(), -1, -media.chargedBytes(), now);
        return true;
    }

    // Called within the lesson transaction after its live reference has been removed.
    void retireDetachedMedia(UUID owner, UUID id) {
        MediaRecord media = owned(owner, id, true);
        if (media.status().charged()) {
            release(media, Status.DELETED, null, clock.instant(), null);
        }
    }

    public void sweep() {
        Instant now = clock.instant();
        Instant staleBefore = now.minus(settings.uploadStale());
        Instant readyBefore = now.minus(UNATTACHED_LIFETIME);
        for (UUID id : repository.sweepCandidates(now, staleBefore, readyBefore)) {
            try {
                transactions.executeWithoutResult(transaction -> repository.find(id, true).ifPresent(media -> {
                    switch (media.status()) {
                        case RESERVED -> release(media, Status.EXPIRED, null, now, now);
                        case UPLOADING -> release(media, Status.EXPIRED, null, now, staleBefore);
                        case READY -> {
                            if (lessons.findLiveLessonByMedia(id).isEmpty()) {
                                release(media, Status.DELETED, null, now, readyBefore);
                            }
                        }
                        default -> { }
                    }
                }));
            } catch (RuntimeException e) {
                LOG.warn("Listening media sweep could not transition media {}", id);
            }
        }
        for (UUID id : repository.purgeCandidates()) {
            try {
                purge(id);
            } catch (RuntimeException e) {
                LOG.warn("Listening media sweep could not purge media {}", id);
            }
        }
        try {
            storage.visitOldTemporaryKeys(readyBefore, key -> {
                if (!repository.hasStorageKey(key)) {
                    LOG.warn("Orphaned Listening media part is older than 24 hours");
                }
            });
        } catch (IOException e) {
            LOG.warn("Listening media temporary directory scan failed");
        }
    }

    private void purge(UUID id) {
        transactions.executeWithoutResult(transaction -> repository.find(id, true)
                .filter(media -> !media.status().charged() && media.purgedAt() == null)
                .ifPresent(media -> {
                    boolean success = false;
                    try {
                        storage.purge(media.storageKey());
                        success = true;
                    } catch (IOException e) {
                        LOG.warn("Listening media purge failed");
                    }
                    repository.recordPurge(id, clock.instant(), success);
                }));
    }

    private static ListeningException finalized(MediaRecord media) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("status", media.status());
        details.put("sizeBytes", media.sizeBytes());
        return new ListeningException(409, "MEDIA_ALREADY_FINALIZED", "Media no longer accepts uploads", details);
    }

    private static ListeningException mismatch() {
        return new ListeningException(400, "SIZE_MISMATCH", "Upload size differs from the reservation");
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 support is required");
        }
    }
}
