package com.toeic.content.listening.entrypoints;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.LessonService.Transition;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.MediaSettings;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(ListeningController.BASE)
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class LessonController {
    private final TokenService auth;
    private final LessonService lessons;
    private final PlaybackToken tokens;
    private final MediaSettings settings;
    private final byte[] serviceKey;

    public LessonController(TokenService auth, LessonService lessons, PlaybackToken tokens, MediaSettings settings,
                            @Value("${services.internal-key:}") String serviceKey) {
        this.auth = auth;
        this.lessons = lessons;
        this.tokens = tokens;
        this.settings = settings;
        this.serviceKey = serviceKey.isBlank() ? new byte[0] : serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    public record CreateRequest(String scope, String title, String description, String topic, String level,
                                String sourceType, UUID mediaId, String youtubeUrl, JsonNode rightsConfirmed) {}
    public record UpdateRequest(JsonNode version, String title, String description, String topic, String level,
                                UUID mediaId, String youtubeUrl, JsonNode linkedQuizId) {}
    public record VersionRequest(JsonNode version) {}
    public record TranscriptRequest(JsonNode version, List<Lesson.Segment> segments) {}
    public record YoutubeResponse(String sourceType, LessonService.YoutubePlayback youtube) {}

    @PostMapping("/lessons")
    ResponseEntity<LessonService.Detail> create(HttpServletRequest request, @RequestBody CreateRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        if (!actor.can("content:write")
                && (Lesson.CATALOG.equals(body.scope()) || !actor.can("listening:private:write"))) {
            throw new ListeningException(403, "FORBIDDEN", "Missing permission to create Listening lessons");
        }
        JsonNode rights = body.rightsConfirmed();
        boolean confirmed = rights != null && rights.isBoolean() && rights.asBoolean();
        return ResponseEntity.status(201).body(lessons.create(actor.userId(), body.scope(), confirmed,
                new Lesson.Metadata(body.title(), body.description(), body.topic(), body.level()),
                body.sourceType(), body.mediaId(), body.youtubeUrl()));
    }

    @GetMapping("/lessons")
    LessonService.CatalogPage catalog(@RequestParam(required = false) String topic,
                                      @RequestParam(required = false) String level,
                                      @RequestParam(required = false) String source,
                                      @RequestParam(required = false) String q,
                                      @RequestParam(defaultValue = "0") int page) {
        return lessons.catalog(topic, level, source, q, page);
    }

    @GetMapping("/lessons/mine")
    LessonService.Page mine(HttpServletRequest request, @RequestParam(required = false) String scope,
                            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page) {
        return lessons.mine(owner(request), scope, status, page);
    }

    @GetMapping("/lessons/{id}")
    LessonService.Detail detail(HttpServletRequest request, @PathVariable UUID id) {
        var actor = ListeningController.authenticated(auth, request);
        return lessons.get(actor.userId(), id, actor.permissions().contains("content:write"));
    }

    @PutMapping("/lessons/{id}")
    LessonService.Detail update(HttpServletRequest request, @PathVariable UUID id, @RequestBody UpdateRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        JsonNode quiz = body.linkedQuizId();
        String quizId = null;
        if (quiz != null && !quiz.isNull()) {
            quizId = quiz.isTextual() ? quiz.asText() : "";
        }
        return lessons.update(actor.userId(), id, integerVersion(body.version()),
                new Lesson.Metadata(body.title(), body.description(), body.topic(), body.level()),
                body.mediaId(), body.youtubeUrl(), quiz != null, quizId,
                actor.can("content:write"), actor.can("listening:private:write"));
    }

    @PostMapping("/lessons/{id}/publish")
    LessonService.Detail publish(HttpServletRequest request, @PathVariable UUID id, @RequestBody VersionRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        return lessons.transition(actor.userId(), id, integerVersion(body.version()), Transition.PUBLISH,
                actor.can("content:write"));
    }

    @PostMapping("/lessons/{id}/archive")
    LessonService.Detail archive(HttpServletRequest request, @PathVariable UUID id, @RequestBody VersionRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        return lessons.transition(actor.userId(), id, integerVersion(body.version()), Transition.ARCHIVE,
                actor.can("content:write"));
    }

    @PostMapping("/lessons/{id}/restore")
    LessonService.Detail restore(HttpServletRequest request, @PathVariable UUID id, @RequestBody VersionRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        return lessons.transition(actor.userId(), id, integerVersion(body.version()), Transition.RESTORE,
                actor.can("content:write"));
    }

    @DeleteMapping("/lessons/{id}")
    ResponseEntity<Void> delete(HttpServletRequest request, @PathVariable UUID id) {
        lessons.delete(owner(request), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/lessons/{id}/transcript")
    LessonService.Transcript transcript(HttpServletRequest request, @PathVariable UUID id) {
        return lessons.transcript(owner(request), id);
    }

    @PutMapping("/lessons/{id}/transcript")
    LessonService.Transcript replaceTranscript(HttpServletRequest request, @PathVariable UUID id,
                                               @RequestBody TranscriptRequest body) {
        var actor = ListeningController.authenticated(auth, request);
        if (body == null) {
            throw LessonService.invalid("body");
        }
        return lessons.replaceTranscript(actor.userId(), id, integerVersion(body.version()), body.segments(),
                actor.can("content:write"), actor.can("listening:private:write"));
    }

    @PostMapping("/lessons/{id}/playback")
    ResponseEntity<?> playback(HttpServletRequest request, @PathVariable UUID id) {
        UUID actor = owner(request);
        var playback = lessons.playback(actor, id);
        Lesson.Source source = playback.source();
        if (source.type() == Lesson.SourceType.YOUTUBE) {
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new YoutubeResponse("YOUTUBE", lessons.youtubePlayback(source.youtubeVideoId())));
        }
        var credential = playback.draftPreview() ? tokens.issueDraftPreview(source.mediaId(), id, actor)
                : tokens.issuePublished(source.mediaId(), id, actor);
        return ListeningController.uploadPlayback(request, source.mediaId(), credential, settings);
    }

    @GetMapping("/lessons/summaries")
    List<LessonService.Summary> summaries(HttpServletRequest request, @RequestParam(required = false) String ids) {
        UUID owner = owner(request);
        if (ids == null || ids.length() > 50 * 37 - 1) {
            throw LessonService.invalid("ids");
        }
        return lessons.summaries(owner, Arrays.stream(ids.split(",", -1)).map(id -> uuid(id, "ids")).toList());
    }

    @GetMapping("/internal/lessons/{id}/access")
    LessonService.Access access(@PathVariable String id, @RequestParam(required = false) String userId,
                                @RequestHeader(name = "X-Service-Key", required = false) String supplied) {
        if (serviceKey.length == 0 || supplied == null
                || !MessageDigest.isEqual(serviceKey, supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ListeningException(403, "FORBIDDEN", "Internal service authentication is required");
        }
        return lessons.access(uuid(userId, "userId"), uuid(id, "id"));
    }

    private UUID owner(HttpServletRequest request) {
        return ListeningController.authenticated(auth, request).userId();
    }

    private static Long integerVersion(JsonNode node) {
        return node != null && node.isIntegralNumber() && node.canConvertToLong() ? node.asLong() : null;
    }

    static UUID uuid(String value, String field) {
        try {
            if (value != null && value.length() == 36) {
                UUID parsed = UUID.fromString(value);
                if (parsed.toString().equalsIgnoreCase(value)) {
                    return parsed;
                }
            }
        } catch (IllegalArgumentException e) {
            throw LessonService.invalid(field);
        }
        throw LessonService.invalid(field);
    }
}
