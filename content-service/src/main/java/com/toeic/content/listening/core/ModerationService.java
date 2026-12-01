package com.toeic.content.listening.core;

import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import com.toeic.content.listening.core.LessonRepository.AdminEntry;
import com.toeic.content.listening.core.LessonRepository.AdminFilter;
import com.toeic.content.listening.core.MediaQuota.Account;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Usage;
import com.toeic.content.listening.core.ModerationRepository.Action;
import com.toeic.content.listening.core.ModerationRepository.Entry;
import com.toeic.content.listening.core.ModerationRepository.ReasonCode;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public class ModerationService {
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_QUERY_LENGTH = 120;
    public static final int MAX_NOTE_LENGTH = 500;
    public static final int MAX_VIDEOS_OVERRIDE = 10_000;

    private final LessonRepository lessons;
    private final MediaRepository media;
    private final ModerationRepository moderation;
    private final MediaStorage storage;
    private final MediaSettings settings;
    private final Clock clock;

    @Autowired
    public ModerationService(LessonRepository lessons, MediaRepository media, ModerationRepository moderation,
                             MediaStorage storage, MediaSettings settings) {
        this(lessons, media, moderation, storage, settings, Clock.systemUTC());
    }

    public ModerationService(LessonRepository lessons, MediaRepository media, ModerationRepository moderation,
                             MediaStorage storage, MediaSettings settings, Clock clock) {
        this.lessons = lessons;
        this.media = media;
        this.moderation = moderation;
        this.storage = storage;
        this.settings = settings;
        this.clock = clock;
    }

    public record SourceSummary(Lesson.SourceType type) {}

    public record AdminLessonItem(UUID id, String scope, LessonPlaybackState status, String title,
                                  String description, String topic, String level, SourceSummary source,
                                  Long sizeBytes, UUID ownerUserId, long version,
                                  Instant createdAt, Instant updatedAt, Instant publishedAt) {}

    public record AdminLessonPage(List<AdminLessonItem> items, int page, int size, long totalItems, int totalPages) {}

    public record QuotaOverrides(Integer maxVideos, Long maxFileBytes, Long maxTotalBytes) {}

    public record EffectiveLimits(Limits LEARNER, Limits TEACHER) {}

    public record UserUsageResponse(UUID userId, Usage usage, QuotaOverrides overrides, EffectiveLimits effectiveLimits) {}

    public record StorageResponse(long usedBytes, long capBytes, long diskFreeBytes) {}

    public record QuotaUpdate(boolean setMaxVideos, Integer maxVideos,
                              boolean setMaxFileBytes, Long maxFileBytes,
                              boolean setMaxTotalBytes, Long maxTotalBytes) {}

    public AdminLessonPage listLessons(String scope, String status, UUID ownerId, String q, int page) {
        if (page < 0) {
            throw validation("page");
        }
        String normalizedScope = normalizeScope(scope);
        LessonPlaybackState normalizedStatus = normalizeStatus(status);
        String normalizedQuery = normalizeQuery(q);
        var filter = new AdminFilter(normalizedScope, normalizedStatus, ownerId, normalizedQuery);
        long total = lessons.countAdminLessons(filter);
        long offset = (long) page * DEFAULT_PAGE_SIZE;
        List<AdminLessonItem> items = offset >= total ? List.of()
                : lessons.adminLessons(filter, offset, DEFAULT_PAGE_SIZE).stream().map(ModerationService::toItem).toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / DEFAULT_PAGE_SIZE);
        return new AdminLessonPage(items, page, DEFAULT_PAGE_SIZE, total, totalPages);
    }

    @Transactional
    public AdminLessonItem takedown(UUID actorUserId, UUID lessonId, long expectedVersion,
                                    ReasonCode reasonCode, String note) {
        if (reasonCode == null) {
            throw validation("reasonCode");
        }
        String normalizedNote = normalizeNote(note);
        Lesson current = lessons.findById(lessonId, true)
                .orElseThrow(() -> new ListeningException(404, "LESSON_NOT_FOUND", "Lesson not found"));
        if (current.status() == LessonPlaybackState.TAKEN_DOWN || current.status() == LessonPlaybackState.DELETED) {
            throw new ListeningException(409, "INVALID_STATE", "Lesson cannot be taken down in current state");
        }
        if (current.version() != expectedVersion) {
            throw new ListeningException(409, "STALE_VERSION", "Lesson version is stale");
        }
        Instant now = clock.instant();
        if (!lessons.takedown(lessonId, expectedVersion, now)) {
            throw new ListeningException(409, "STALE_VERSION", "Lesson version is stale");
        }
        moderation.insert(new Entry(UUID.randomUUID(), actorUserId, lessonId, current.owner(),
                Action.TAKEDOWN, reasonCode, normalizedNote, now));
        return reloadAdminItem(lessonId);
    }

    @Transactional
    public AdminLessonItem restore(UUID actorUserId, UUID lessonId, long expectedVersion) {
        Lesson current = lessons.findById(lessonId, true)
                .orElseThrow(() -> new ListeningException(404, "LESSON_NOT_FOUND", "Lesson not found"));
        if (current.status() != LessonPlaybackState.TAKEN_DOWN) {
            throw new ListeningException(409, "INVALID_STATE", "Lesson is not taken down");
        }
        if (current.version() != expectedVersion) {
            throw new ListeningException(409, "STALE_VERSION", "Lesson version is stale");
        }
        Instant now = clock.instant();
        if (!lessons.restoreFromTakedown(lessonId, expectedVersion, now)) {
            throw new ListeningException(409, "STALE_VERSION", "Lesson version is stale");
        }
        moderation.insert(new Entry(UUID.randomUUID(), actorUserId, lessonId, current.owner(),
                Action.RESTORE, null, null, now));
        return reloadAdminItem(lessonId);
    }

    public UserUsageResponse getUserUsage(UUID userId) {
        return toUsageResponse(userId, media.account(userId));
    }

    @Transactional
    public UserUsageResponse updateUserQuota(UUID actorUserId, UUID userId, QuotaUpdate update) {
        if (update.setMaxVideos() && update.maxVideos() != null
                && (update.maxVideos() < 0 || update.maxVideos() > MAX_VIDEOS_OVERRIDE)) {
            throw validation("maxVideos");
        }
        if (update.setMaxFileBytes() && update.maxFileBytes() != null
                && (update.maxFileBytes() <= 0 || update.maxFileBytes() > settings.globalCapBytes())) {
            throw validation("maxFileBytes");
        }
        if (update.setMaxTotalBytes() && update.maxTotalBytes() != null
                && (update.maxTotalBytes() <= 0 || update.maxTotalBytes() > settings.globalCapBytes())) {
            throw validation("maxTotalBytes");
        }
        Instant now = clock.instant();
        Account updated = media.upsertQuotaOverrides(
                userId,
                update.setMaxVideos(), update.maxVideos(),
                update.setMaxFileBytes(), update.maxFileBytes(),
                update.setMaxTotalBytes(), update.maxTotalBytes(),
                now);
        moderation.insert(new Entry(UUID.randomUUID(), actorUserId, null, userId,
                Action.QUOTA_SET, null, quotaSummary(update), now));
        return toUsageResponse(userId, updated);
    }

    public StorageResponse storageStatus() {
        long usedBytes = media.storageUsage(settings.purgeMaxAttempts()).allocatedBytes();
        long diskFreeBytes;
        try {
            diskFreeBytes = storage.usableSpace();
        } catch (IOException ex) {
            throw new ListeningException(503, "STORAGE_UNAVAILABLE", "Media storage is unavailable");
        }
        return new StorageResponse(usedBytes, settings.globalCapBytes(), diskFreeBytes);
    }

    private AdminLessonItem reloadAdminItem(UUID lessonId) {
        Lesson updated = lessons.findById(lessonId, false)
                .orElseThrow(() -> new ListeningException(404, "LESSON_NOT_FOUND", "Lesson not found"));
        Long sizeBytes = null;
        if (updated.source().type() == Lesson.SourceType.UPLOAD && updated.source().mediaId() != null) {
            sizeBytes = media.find(updated.source().mediaId(), false).map(MediaRecord::sizeBytes).orElse(null);
        }
        return toItem(new AdminEntry(updated, sizeBytes));
    }

    private UserUsageResponse toUsageResponse(UUID userId, Account account) {
        return new UserUsageResponse(
                userId,
                account.usage(),
                new QuotaOverrides(account.maxVideos(), account.maxFileBytes(), account.maxTotalBytes()),
                new EffectiveLimits(account.apply(settings.learner()), account.apply(settings.teacher())));
    }

    private static AdminLessonItem toItem(AdminEntry entry) {
        Lesson lesson = entry.lesson();
        return new AdminLessonItem(
                lesson.id(),
                lesson.scope(),
                lesson.status(),
                lesson.metadata().title(),
                lesson.metadata().description(),
                lesson.metadata().topic(),
                lesson.metadata().level(),
                new SourceSummary(lesson.source().type()),
                entry.sizeBytes(),
                lesson.owner(),
                lesson.version(),
                lesson.createdAt(),
                lesson.updatedAt(),
                lesson.publishedAt());
    }

    private static String normalizeScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return null;
        }
        if (Lesson.PRIVATE.equals(scope) || Lesson.CATALOG.equals(scope)) {
            return scope;
        }
        throw validation("scope");
    }

    private static LessonPlaybackState normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return LessonPlaybackState.valueOf(status);
        } catch (IllegalArgumentException ex) {
            throw validation("status");
        }
    }

    private static String normalizeQuery(String q) {
        if (q == null) {
            return null;
        }
        String trimmed = q.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            throw validation("q");
        }
        return trimmed;
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_NOTE_LENGTH) {
            throw validation("note");
        }
        return trimmed;
    }

    private static String quotaSummary(QuotaUpdate update) {
        var fields = new java.util.ArrayList<String>(3);
        if (update.setMaxVideos()) {
            fields.add("maxVideos");
        }
        if (update.setMaxFileBytes()) {
            fields.add("maxFileBytes");
        }
        if (update.setMaxTotalBytes()) {
            fields.add("maxTotalBytes");
        }
        return fields.isEmpty() ? "none" : "updated:" + String.join(",", fields);
    }

    private static ListeningException validation(String field) {
        return new ListeningException(400, "VALIDATION_FAILED", "Invalid request field", Map.of("field", field));
    }
}
