package com.toeic.content.listening.core;

import static com.toeic.content.listening.core.Lesson.CATALOG;
import static com.toeic.content.listening.core.Lesson.PRIVATE;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.toeic.content.listening.core.Lesson.Metadata;
import com.toeic.content.listening.core.Lesson.Segment;
import com.toeic.content.listening.core.Lesson.Source;
import com.toeic.content.listening.core.Lesson.SourceType;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import com.toeic.content.listening.core.LessonRepository.CatalogFilter;
import com.toeic.content.listening.core.LessonRepository.LinkedQuiz;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

public final class LessonService {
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
    private final int privateLimit;
    private final int catalogLimit;
    private final int catalogPageSize;
    private final TransactionOperations writes;
    private final TransactionOperations reads;
    private final Clock clock;

    public LessonService(LessonRepository lessons, LessonAccessPort access, MediaRepository media,
                         MediaService mediaService, YoutubeVideoStatusChecker youtube, boolean youtubeEnabled,
                         int privateLimit, int catalogLimit, int catalogPageSize, TransactionOperations writes,
                         TransactionOperations reads, Clock clock) {
        if (privateLimit <= 0) {
            throw new IllegalArgumentException("LISTENING_MAX_PRIVATE_LESSONS must be positive");
        }
        if (catalogLimit <= 0 || catalogPageSize <= 0 || catalogPageSize > 50) {
            throw new IllegalArgumentException("Invalid Listening catalog limit or page size");
        }
        this.lessons = lessons;
        this.access = access;
        this.media = media;
        this.mediaService = mediaService;
        this.youtube = youtube;
        this.youtubeEnabled = youtubeEnabled;
        this.privateLimit = privateLimit;
        this.catalogLimit = catalogLimit;
        this.catalogPageSize = catalogPageSize;
        this.writes = writes;
        this.reads = reads;
        this.clock = clock;
    }

    public record MediaView(UUID mediaId, Long sizeBytes, Boolean faststart) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SourceView(SourceType type, MediaView media, String youtubeVideoId, Boolean embed,
                             YoutubeVideoStatusChecker.Reason reason) {}
    public record TranscriptInfo(boolean available, int segmentCount) {}
    public record ExerciseInfo(boolean available, int questionCount) {}
    public record Detail(UUID id, String scope, LessonPlaybackState status, String title, String description,
                         String topic, String level, SourceView source, TranscriptInfo transcript, LinkedQuiz linkedQuiz,
                         ExerciseInfo exercises, boolean isOwner, long version, Instant createdAt, Instant updatedAt,
                         Instant publishedAt) {}
    public record Summary(UUID id, String title, String scope, LessonPlaybackState status, SourceType sourceType,
                          String topic, String level, Instant updatedAt) {}
    public record Page(List<Detail> items, long total, int page, int size) {}
    public record CatalogSource(SourceType type) {}
    public record CatalogItem(UUID id, String title, String description, String topic, String level,
                              CatalogSource source, Instant publishedAt, boolean hasTranscript, boolean hasLinkedQuiz,
                              boolean hasExercises) {}
    public record CatalogPage(List<CatalogItem> items, long total, int page, int size) {}
    public enum Transition {
        PUBLISH(LessonPlaybackState.DRAFT, LessonPlaybackState.PUBLISHED),
        ARCHIVE(LessonPlaybackState.PUBLISHED, LessonPlaybackState.ARCHIVED),
        RESTORE(LessonPlaybackState.ARCHIVED, LessonPlaybackState.PUBLISHED);

        private final LessonPlaybackState from;
        private final LessonPlaybackState to;

        Transition(LessonPlaybackState from, LessonPlaybackState to) {
            this.from = from;
            this.to = to;
        }
    }

    public record Transcript(long version, List<Segment> segments) {}
    public record Access(boolean accessible, String scope, LessonPlaybackState status) {}
    public record Playback(Source source, boolean draftPreview) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record YoutubePlayback(String videoId, boolean embed, YoutubeVideoStatusChecker.Reason reason,
                                  String watchUrl) {}

    public Detail create(UUID owner, String scope, Boolean confirmed, Metadata metadata,
                         String type, UUID mediaId, String youtubeUrl) {
        boolean catalog = CATALOG.equals(scope);
        if (!catalog && !PRIVATE.equals(scope)) {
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
            long count = catalog ? lessons.countActiveCatalog(owner) : lessons.count(owner, PRIVATE, null);
            if (count >= (catalog ? catalogLimit : privateLimit)) {
                throw new ListeningException(409, "LIMIT_REACHED", catalog
                        ? "Catalog lesson limit has been reached" : "Private lesson limit has been reached");
            }
            attach(owner, null, source);
            Instant now = clock.instant();
            Lesson lesson = new Lesson(UUID.randomUUID(), owner, scope,
                    catalog ? LessonPlaybackState.DRAFT : LessonPlaybackState.PUBLISHED,
                    metadata, source, null, now, 0, now, now, catalog ? null : now);
            lessons.insert(lesson);
            return detail(lesson, owner);
        });
    }

    public Detail get(UUID actor, UUID id) {
        return get(actor, id, true);
    }

    public Detail get(UUID actor, UUID id, boolean canWriteContent) {
        return reads.execute(tx -> {
            Lesson lesson = readable(actor, id);
            if (CATALOG.equals(lesson.scope()) && lesson.status() == LessonPlaybackState.DRAFT && !canWriteContent) {
                throw notFound();
            }
            return detail(lesson, actor);
        });
    }

    public Page mine(UUID owner, String scope, String status, int page) {
        if (scope != null && !PRIVATE.equals(scope) && !CATALOG.equals(scope)) {
            throw invalid("scope");
        }
        if (page < 0) {
            throw invalid("page");
        }
        String selectedScope = scope == null ? PRIVATE : scope;
        LessonPlaybackState filter = parseStatus(status);
        return reads.execute(tx -> new Page(
                lessons.mine(owner, selectedScope, filter, (long) page * PAGE_SIZE, PAGE_SIZE).stream()
                        .map(lesson -> detail(lesson, owner)).toList(),
                lessons.count(owner, selectedScope, filter), page, PAGE_SIZE));
    }

    public CatalogPage catalog(String topic, String level, String source, String query, int page) {
        validateTopicAndLevel(topic, level);
        SourceType sourceType = null;
        if (source != null) {
            try {
                sourceType = SourceType.valueOf(source);
            } catch (IllegalArgumentException e) {
                throw invalid("source");
            }
        }
        if (query != null && invalidText(query, 120)) {
            throw invalid("q");
        }
        if (page < 0) {
            throw invalid("page");
        }
        var filter = new CatalogFilter(topic, level, sourceType, query);
        return reads.execute(tx -> new CatalogPage(
                lessons.catalog(filter, (long) page * catalogPageSize, catalogPageSize).stream().map(entry -> {
                    Metadata meta = entry.metadata();
                    return new CatalogItem(entry.id(), meta.title(), meta.description(), meta.topic(), meta.level(),
                            new CatalogSource(entry.source()), entry.publishedAt(), entry.hasTranscript(),
                            entry.hasLinkedQuiz(), entry.hasExercises());
                }).toList(), lessons.countCatalog(filter), page, catalogPageSize));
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

    public Detail update(UUID owner, UUID id, Long version, Metadata metadata, UUID mediaId, String youtubeUrl,
                         boolean replaceLinkedQuiz, String linkedQuizId, boolean canWriteContent,
                         boolean canWritePrivate) {
        Lesson initial = owned(owner, id, false);
        requireEditPermission(initial, canWriteContent, canWritePrivate);
        requireMetadataEditable(initial, version, mediaId, youtubeUrl);
        validate(metadata);
        boolean lockedSource = CATALOG.equals(initial.scope()) && initial.status() != LessonPlaybackState.DRAFT;
        Source requested = lockedSource ? null
                : youtubeUrl != null ? youtubeSource(youtubeUrl) : mediaId != null ? upload(mediaId) : null;
        return writes.execute(tx -> {
            lessons.lockOwner(owner);
            Lesson old = owned(owner, id, true);
            requireMetadataEditable(old, version, mediaId, youtubeUrl);
            if (CATALOG.equals(old.scope()) && old.status() == LessonPlaybackState.PUBLISHED) {
                requireTopicAndLevel(metadata);
            }
            Source source = requested == null ? old.source() : requested;
            if (requested != null) {
                attach(owner, id, source);
            }
            UUID quiz = old.linkedQuizId();
            if (CATALOG.equals(old.scope()) && replaceLinkedQuiz) {
                quiz = parseLinkedQuiz(linkedQuizId);
                requireLinkedQuiz(owner, quiz);
            }
            Lesson next = revise(old, old.status(), metadata, source, quiz, old.publishedAt());
            lessons.update(next);
            UUID detached = old.source().mediaId();
            if (detached != null && !detached.equals(source.mediaId())) {
                mediaService.retireDetachedMedia(owner, detached);
            }
            return detail(next, owner);
        });
    }

    public Detail transition(UUID owner, UUID id, Long version, Transition action, boolean canWriteContent) {
        return writes.execute(tx -> {
            Lesson old = owned(owner, id, true);
            if (!CATALOG.equals(old.scope())) {
                throw notFound();
            }
            requireEditPermission(old, canWriteContent, false);
            if (old.status() == LessonPlaybackState.TAKEN_DOWN) {
                throw notFound();
            }
            requireVersion(old, version);
            if (old.status() != action.from) {
                throw invalidState();
            }
            Instant publishedAt = old.publishedAt();
            if (action == Transition.PUBLISH) {
                Metadata meta = old.metadata();
                validate(meta);
                requireTopicAndLevel(meta);
                if (old.rightsConfirmedAt() == null) {
                    throw invalid("rightsConfirmed");
                }
                if (!hasPublishableSource(old)) {
                    throw invalid(old.source().type() == SourceType.UPLOAD ? "mediaId" : "youtubeUrl");
                }
                requireLinkedQuiz(owner, old.linkedQuizId());
                publishedAt = clock.instant();
            } else if (action == Transition.RESTORE && !hasPublishableSource(old)) {
                throw invalidState();
            }
            Lesson next = revise(old, action.to, old.metadata(), old.source(), old.linkedQuizId(), publishedAt);
            lessons.update(next);
            return detail(next, owner);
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

    public Transcript transcript(UUID actor, UUID id) {
        return reads.execute(tx -> {
            Lesson lesson = readable(actor, id);
            return new Transcript(lesson.version(), lessons.transcript(id));
        });
    }

    public Transcript replaceTranscript(UUID owner, UUID id, Long version, List<Segment> segments,
                                        boolean canWriteContent, boolean canWritePrivate) {
        return writes.execute(tx -> {
            Lesson old = owned(owner, id, true);
            requireEditPermission(old, canWriteContent, canWritePrivate);
            requireEditable(old);
            requireVersion(old, version);
            TranscriptValidation.validate(segments);
            Lesson next = revise(old, old.status(), old.metadata(), old.source(), old.linkedQuizId(), old.publishedAt());
            lessons.update(next);
            lessons.replaceTranscript(id, segments);
            return new Transcript(next.version(), segments);
        });
    }

    public Playback playback(UUID actor, UUID id) {
        return reads.execute(tx -> {
            Lesson lesson = readable(actor, id);
            boolean preview = CATALOG.equals(lesson.scope()) && lesson.status() == LessonPlaybackState.DRAFT;
            if (!preview && lesson.status() != LessonPlaybackState.PUBLISHED) {
                throw notFound();
            }
            if (lesson.source().type() == SourceType.UPLOAD) {
                media.find(lesson.source().mediaId(), false)
                        .filter(record -> record.status() == MediaRecord.Status.READY
                                && record.owner().equals(lesson.owner()))
                        .orElseThrow(MediaPlayback::unavailable);
            }
            return new Playback(lesson.source(), preview);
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
                .filter(binding -> CATALOG.equals(binding.scope())
                        || (PRIVATE.equals(binding.scope()) && user.equals(binding.owner())))
                .map(binding -> new Access(binding.status() == LessonPlaybackState.PUBLISHED,
                        binding.scope(), binding.status()))
                .orElseGet(() -> new Access(false, null, null)));
    }

    private Detail detail(Lesson lesson, UUID actor) {
        Source source = lesson.source();
        MediaView mediaView = source.mediaId() == null ? null : media.find(source.mediaId(), false)
                .map(record -> new MediaView(record.id(), record.sizeBytes(), record.faststart())).orElse(null);
        var snapshot = source.youtubeStatus();
        var sourceView = new SourceView(source.type(), mediaView, source.youtubeVideoId(),
                snapshot == null ? null : snapshot.embed(), snapshot == null ? null : snapshot.reason());
        int segments = lessons.segmentCount(lesson.id());
        int questionCount = CATALOG.equals(lesson.scope()) ? lessons.exerciseQuestionCount(lesson.id()) : 0;
        Metadata meta = lesson.metadata();
        LinkedQuiz quiz = CATALOG.equals(lesson.scope())
                ? lessons.linkedQuiz(lesson.owner(), lesson.linkedQuizId(), false).orElse(null) : null;
        return new Detail(lesson.id(), lesson.scope(), lesson.status(), meta.title(), meta.description(), meta.topic(),
                meta.level(), sourceView, new TranscriptInfo(segments > 0, segments), quiz,
                new ExerciseInfo(questionCount > 0, questionCount), lesson.owner().equals(actor), lesson.version(),
                lesson.createdAt(), lesson.updatedAt(), lesson.publishedAt());
    }

    private Lesson owned(UUID owner, UUID id, boolean lock) {
        return lessons.findOwned(owner, id, lock).orElseThrow(LessonService::notFound);
    }

    private Lesson readable(UUID actor, UUID id) {
        return lessons.findReadable(actor, id).orElseThrow(LessonService::notFound);
    }

    private static void requireEditPermission(Lesson lesson, boolean canWriteContent, boolean canWritePrivate) {
        if (!canWriteContent && !(PRIVATE.equals(lesson.scope()) && canWritePrivate)) {
            throw new ListeningException(403, "FORBIDDEN", "Missing permission to modify Listening lessons");
        }
    }

    private static void requireEditable(Lesson lesson) {
        if (lesson.status() == LessonPlaybackState.PUBLISHED) {
            return;
        }
        if (!CATALOG.equals(lesson.scope())) {
            throw notFound();
        }
        if (lesson.status() != LessonPlaybackState.DRAFT) {
            throw invalidState();
        }
    }

    private static void requireMetadataEditable(Lesson lesson, Long version, UUID mediaId, String youtubeUrl) {
        if (lesson.status() == LessonPlaybackState.PUBLISHED || lesson.status() == LessonPlaybackState.DRAFT) {
            requireVersion(lesson, version);
        }
        if (CATALOG.equals(lesson.scope()) && (lesson.status() == LessonPlaybackState.ARCHIVED
                || lesson.status() == LessonPlaybackState.PUBLISHED)) {
            var source = lesson.source();
            if ((mediaId != null && !mediaId.equals(source.mediaId()))
                    || (youtubeUrl != null && (source.type() != SourceType.YOUTUBE
                    || !YoutubeUrl.videoId(youtubeUrl).equals(source.youtubeVideoId())))) {
                throw new ListeningException(409, "SOURCE_LOCKED", "Lesson source cannot be changed");
            }
        }
        requireEditable(lesson);
        if (mediaId != null && youtubeUrl != null) {
            throw invalid("mediaId");
        }
    }

    private boolean hasPublishableSource(Lesson lesson) {
        Source source = lesson.source();
        if (source.type() == SourceType.UPLOAD) {
            return media.find(source.mediaId(), true).filter(record -> record.status() == MediaRecord.Status.READY
                    && lesson.owner().equals(record.owner())).isPresent();
        }
        return youtubeEnabled && source.checkedAt() != null && source.youtubeStatus() != null;
    }

    private void requireLinkedQuiz(UUID owner, UUID quiz) {
        if (quiz != null && lessons.linkedQuiz(owner, quiz, true).isEmpty()) {
            throw new ListeningException(409, "LINKED_QUIZ_INVALID", "Linked quiz is not available");
        }
    }

    private static UUID parseLinkedQuiz(String value) {
        if (value == null) {
            return null;
        }
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException e) {
            throw invalid("linkedQuizId");
        }
        throw invalid("linkedQuizId");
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

    private Lesson revise(Lesson old, LessonPlaybackState status, Metadata metadata, Source source, UUID quiz,
                          Instant publishedAt) {
        return new Lesson(old.id(), old.owner(), old.scope(), status, metadata, source, quiz, old.rightsConfirmedAt(),
                old.version() + 1, old.createdAt(), clock.instant(), publishedAt);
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

    static void requireVersion(Lesson lesson, Long version) {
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
        validateTopicAndLevel(metadata.topic(), metadata.level());
    }

    private static void validateTopicAndLevel(String topic, String level) {
        if (topic != null && !TOPICS.contains(topic)) {
            throw invalid("topic");
        }
        if (level != null && !LEVELS.contains(level)) {
            throw invalid("level");
        }
    }

    private static void requireTopicAndLevel(Metadata metadata) {
        if (metadata.topic() == null) {
            throw invalid("topic");
        }
        if (metadata.level() == null) {
            throw invalid("level");
        }
    }

    private static boolean invalidText(String value, int max) {
        return value.indexOf(0) >= 0 || value.codePointCount(0, value.length()) > max;
    }

    public static ListeningException invalid(String field) {
        return new ListeningException(400, "VALIDATION_FAILED", "Invalid request field", Map.of("field", field));
    }

    static ListeningException notFound() {
        return new ListeningException(404, "NOT_FOUND", "Listening lesson or media was not found");
    }

    static ListeningException invalidState() {
        return new ListeningException(409, "INVALID_STATE", "Lesson is not in the required state");
    }
}
