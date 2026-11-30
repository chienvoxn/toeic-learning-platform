package com.toeic.content.listening.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.toeic.content.listening.core.Lesson.Metadata;
import com.toeic.content.listening.core.Lesson.Segment;
import com.toeic.content.listening.core.Lesson.Source;
import com.toeic.content.listening.core.Lesson.SourceType;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

public final class LessonService {
    private static final String PRIVATE = "PRIVATE";
    private static final int PAGE_SIZE = 20;
    private static final Set<String> TOPICS = Set.of("BUSINESS", "TRAVEL", "OFFICE", "DAILY_LIFE",
            "TECHNOLOGY", "HEALTH", "EDUCATION", "OTHER");
    private static final Set<String> LEVELS = Set.of("BEGINNER", "INTERMEDIATE", "ADVANCED");

    private final LessonRepository lessons;
    private final LessonAccessPort access;
    private final MediaRepository media;
    private final MediaService mediaService;
    private final YoutubeVideoStatusChecker youtube;
    private final boolean youtubeEnabled;
    private final int limit;
    private final TransactionOperations writes;
    private final TransactionOperations reads;
    private final Clock clock;

    public LessonService(LessonRepository lessons, LessonAccessPort access, MediaRepository media,
                         MediaService mediaService, YoutubeVideoStatusChecker youtube, boolean youtubeEnabled,
                         int limit, TransactionOperations writes, TransactionOperations reads, Clock clock) {
        if (limit <= 0) {
            throw new IllegalArgumentException("LISTENING_MAX_PRIVATE_LESSONS must be positive");
        }
        this.lessons = lessons;
        this.access = access;
        this.media = media;
        this.mediaService = mediaService;
        this.youtube = youtube;
        this.youtubeEnabled = youtubeEnabled;
        this.limit = limit;
        this.writes = writes;
        this.reads = reads;
        this.clock = clock;
    }

    public record MediaView(UUID mediaId, Long sizeBytes, Boolean faststart) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SourceView(SourceType type, MediaView media, String youtubeVideoId, Boolean embed,
                             YoutubeVideoStatusChecker.Reason reason) {}
    public record TranscriptInfo(boolean available, int segmentCount) {}
    public record Detail(UUID id, String scope, LessonPlaybackState status, String title, String description,
                         String topic, String level, SourceView source, TranscriptInfo transcript, UUID linkedQuiz,
                         boolean isOwner, long version, Instant createdAt, Instant updatedAt, Instant publishedAt) {}
    public record Summary(UUID id, String title, String scope, LessonPlaybackState status, SourceType sourceType,
                          String topic, String level, Instant updatedAt) {}
    public record Page(List<Detail> items, long total, int page, int size) {}
    public record Transcript(long version, List<Segment> segments) {}
    public record Access(boolean accessible, String scope, LessonPlaybackState status) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record YoutubePlayback(String videoId, boolean embed, YoutubeVideoStatusChecker.Reason reason,
                                  String watchUrl) {}

    public Detail create(UUID owner, String scope, Boolean confirmed, Metadata metadata,
                         String type, UUID mediaId, String youtubeUrl) {
        if (!PRIVATE.equals(scope)) {
            throw invalid("scope");
        }
        if (!Boolean.TRUE.equals(confirmed)) {
            throw invalid("rightsConfirmed");
        }
        validate(metadata);
        Source source = switch (type == null ? "" : type) {
            case "UPLOAD" -> {
                if (mediaId == null || youtubeUrl != null) {
                    throw invalid("mediaId");
                }
                yield upload(mediaId);
            }
            case "YOUTUBE" -> {
                if (mediaId != null) {
                    throw invalid("mediaId");
                }
                yield youtubeSource(youtubeUrl);
            }
            default -> throw invalid("sourceType");
        };
        return writes.execute(tx -> {
            lessons.lockOwner(owner);
            if (lessons.count(owner, null) >= limit) {
                throw new ListeningException(409, "LIMIT_REACHED", "Private lesson limit has been reached");
            }
            attach(owner, null, source);
            Instant now = clock.instant();
            Lesson lesson = new Lesson(UUID.randomUUID(), owner, PRIVATE, LessonPlaybackState.PUBLISHED,
                    metadata, source, 0, now, now, now);
            lessons.insert(lesson);
            return detail(lesson);
        });
    }

    public Detail get(UUID owner, UUID id) {
        return reads.execute(tx -> detail(owned(owner, id, false)));
    }

    public Page mine(UUID owner, String scope, String status, int page) {
        if (scope != null && !PRIVATE.equals(scope)) {
            throw invalid("scope");
        }
        if (page < 0) {
            throw invalid("page");
        }
        LessonPlaybackState filter = parseStatus(status);
        return reads.execute(tx -> new Page(
                lessons.mine(owner, filter, (long) page * PAGE_SIZE, PAGE_SIZE).stream().map(this::detail).toList(),
                lessons.count(owner, filter), page, PAGE_SIZE));
    }

    public List<Summary> summaries(UUID owner, List<UUID> ids) {
        if (ids == null || ids.size() > 50) {
            throw invalid("ids");
        }
        return reads.execute(tx -> lessons.summaries(owner, ids).stream().map(lesson ->
                new Summary(lesson.id(), lesson.metadata().title(), lesson.scope(), lesson.status(),
                        lesson.source().type(), lesson.metadata().topic(), lesson.metadata().level(),
                        lesson.updatedAt())).toList());
    }

    public Detail update(UUID owner, UUID id, Long version, Metadata metadata, UUID mediaId, String youtubeUrl) {
        requireVersion(editable(owner, id, false), version);
        validate(metadata);
        if (mediaId != null && youtubeUrl != null) {
            throw invalid("mediaId");
        }
        Source requested = youtubeUrl != null ? youtubeSource(youtubeUrl) : mediaId != null ? upload(mediaId) : null;
        return writes.execute(tx -> {
            lessons.lockOwner(owner);
            Lesson old = editable(owner, id, true);
            requireVersion(old, version);
            Source source = requested == null ? old.source() : requested;
            if (requested != null) {
                attach(owner, id, source);
            }
            Lesson next = revise(old, metadata, source);
            lessons.update(next);
            UUID detached = old.source().mediaId();
            if (detached != null && !detached.equals(source.mediaId())) {
                mediaService.retireDetachedMedia(owner, detached);
            }
            return detail(next);
        });
    }

    public void delete(UUID owner, UUID id) {
        writes.executeWithoutResult(tx -> {
            lessons.lockOwner(owner);
            Lesson old = owned(owner, id, true);
            lessons.delete(id, clock.instant());
            if (old.source().mediaId() != null) {
                mediaService.retireDetachedMedia(owner, old.source().mediaId());
            }
        });
    }

    public Transcript transcript(UUID owner, UUID id) {
        return reads.execute(tx -> {
            Lesson lesson = owned(owner, id, false);
            return new Transcript(lesson.version(), lessons.transcript(id));
        });
    }

    public Transcript replaceTranscript(UUID owner, UUID id, Long version, List<Segment> segments) {
        return writes.execute(tx -> {
            Lesson old = editable(owner, id, true);
            requireVersion(old, version);
            TranscriptValidation.validate(segments);
            Lesson next = revise(old, old.metadata(), old.source());
            lessons.update(next);
            lessons.replaceTranscript(id, segments);
            return new Transcript(next.version(), segments);
        });
    }

    public Source playback(UUID owner, UUID id) {
        return reads.execute(tx -> {
            Lesson lesson = editable(owner, id, false);
            if (lesson.source().type() == SourceType.UPLOAD) {
                media.find(lesson.source().mediaId(), false)
                        .filter(record -> record.status() == MediaRecord.Status.READY && record.owner().equals(owner))
                        .orElseThrow(MediaPlayback::unavailable);
            }
            return lesson.source();
        });
    }

    public YoutubePlayback youtubePlayback(String videoId) {
        var result = youtubeEnabled ? youtube.check(videoId)
                : YoutubeVideoStatusChecker.Result.denied(YoutubeVideoStatusChecker.Reason.STATUS_UNKNOWN);
        return new YoutubePlayback(videoId, result.embed(), result.reason(),
                "https://www.youtube.com/watch?v=" + videoId);
    }

    public Access access(UUID user, UUID id) {
        return reads.execute(tx -> access.playbackBinding(id)
                .filter(binding -> PRIVATE.equals(binding.scope()) && user.equals(binding.owner()))
                .map(binding -> new Access(binding.status() == LessonPlaybackState.PUBLISHED,
                        binding.scope(), binding.status()))
                .orElseGet(() -> new Access(false, null, null)));
    }

    private Detail detail(Lesson lesson) {
        Source source = lesson.source();
        MediaView mediaView = source.mediaId() == null ? null : media.find(source.mediaId(), false)
                .map(record -> new MediaView(record.id(), record.sizeBytes(), record.faststart())).orElse(null);
        var snapshot = source.youtubeStatus();
        var sourceView = new SourceView(source.type(), mediaView, source.youtubeVideoId(),
                snapshot == null ? null : snapshot.embed(), snapshot == null ? null : snapshot.reason());
        int segments = lessons.segmentCount(lesson.id());
        Metadata meta = lesson.metadata();
        return new Detail(lesson.id(), lesson.scope(), lesson.status(), meta.title(), meta.description(), meta.topic(),
                meta.level(), sourceView, new TranscriptInfo(segments > 0, segments), null, true, lesson.version(),
                lesson.createdAt(), lesson.updatedAt(), lesson.publishedAt());
    }

    private Lesson owned(UUID owner, UUID id, boolean lock) {
        return lessons.findOwnedPrivate(owner, id, lock).orElseThrow(LessonService::notFound);
    }

    private Lesson editable(UUID owner, UUID id, boolean lock) {
        Lesson lesson = owned(owner, id, lock);
        if (lesson.status() != LessonPlaybackState.PUBLISHED) {
            throw notFound();
        }
        return lesson;
    }

    private void attach(UUID owner, UUID id, Source source) {
        if (source.type() == SourceType.UPLOAD) {
            MediaRecord record = media.find(source.mediaId(), true).filter(item -> owner.equals(item.owner()))
                    .orElseThrow(LessonService::notFound);
            if (record.status() != MediaRecord.Status.READY) {
                throw new ListeningException(409, "MEDIA_NOT_READY", "Media is not ready");
            }
            if (access.findLiveLessonByMedia(record.id()).filter(attached -> !attached.lessonId().equals(id)).isPresent()) {
                throw new ListeningException(409, "MEDIA_ALREADY_ATTACHED", "Media is attached to another lesson");
            }
        }
    }

    private Lesson revise(Lesson old, Metadata metadata, Source source) {
        return new Lesson(old.id(), old.owner(), old.scope(), old.status(), metadata, source,
                old.version() + 1, old.createdAt(), clock.instant(), old.publishedAt());
    }

    private static Source upload(UUID mediaId) {
        return new Source(SourceType.UPLOAD, mediaId, null, null, null);
    }

    private Source youtubeSource(String url) {
        if (!youtubeEnabled) {
            throw new ListeningException(409, "YOUTUBE_DISABLED", "YouTube lessons are disabled");
        }
        String id = YoutubeUrl.videoId(url);
        return new Source(SourceType.YOUTUBE, null, id, youtube.check(id), clock.instant());
    }

    private static void requireVersion(Lesson lesson, Long version) {
        if (version == null || version < 0) {
            throw invalid("version");
        }
        if (version != lesson.version()) {
            throw new ListeningException(409, "STALE_VERSION", "Lesson has changed");
        }
    }

    private static LessonPlaybackState parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return LessonPlaybackState.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw invalid("status");
        }
    }

    private static void validate(Metadata metadata) {
        if (metadata.title() == null || metadata.title().isBlank() || invalidText(metadata.title(), 160)) {
            throw invalid("title");
        }
        if (metadata.description() != null && invalidText(metadata.description(), 2000)) {
            throw invalid("description");
        }
        if (metadata.topic() != null && !TOPICS.contains(metadata.topic())) {
            throw invalid("topic");
        }
        if (metadata.level() != null && !LEVELS.contains(metadata.level())) {
            throw invalid("level");
        }
    }

    private static boolean invalidText(String value, int max) {
        return value.indexOf(0) >= 0 || value.codePointCount(0, value.length()) > max;
    }

    public static ListeningException invalid(String field) {
        return new ListeningException(400, "VALIDATION_FAILED", "Invalid request field", Map.of("field", field));
    }

    private static ListeningException notFound() {
        return new ListeningException(404, "NOT_FOUND", "Listening lesson or media was not found");
    }
}
