package com.toeic.interaction.listening.entrypoints;

import com.toeic.interaction.adapters.security.IdentityClient;
import com.toeic.interaction.adapters.security.TokenService.Actor;
import com.toeic.interaction.listening.core.ListeningException;
import com.toeic.interaction.listening.core.ListeningNote;
import com.toeic.interaction.listening.core.ListeningProgress;
import com.toeic.interaction.listening.core.ListeningService;
import com.toeic.interaction.listening.core.PageResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(ListeningController.BASE)
public class ListeningController {
    public static final String BASE = "/api/v1/interactions/listening";

    private final IdentityClient identity;
    private final ListeningService service;

    public ListeningController(IdentityClient identity, ListeningService service) {
        this.identity = identity;
        this.service = service;
    }

    public record UpsertProgressRequest(
            BigDecimal lastPositionMs,
            BigDecimal maxPositionMs,
            BigDecimal playbackRate,
            Boolean ended) {}

    public record CreateNoteRequest(Long positionMs, String body) {}

    public record UpdateNoteRequest(JsonNode version, Long positionMs, String body) {}

    @PutMapping("/progress/{lessonId}")
    public ListeningProgress upsertProgress(
            @PathVariable String lessonId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer,
            @RequestBody UpsertProgressRequest body) {
        Actor actor = requireWriteActor(bearer);
        return service.upsertProgress(
                actor.userId(),
                parseUuid(lessonId, "lessonId"),
                body.lastPositionMs(),
                body.maxPositionMs(),
                body.playbackRate(),
                body.ended());
    }

    @GetMapping("/progress/{lessonId}")
    public ListeningProgress getProgress(
            @PathVariable String lessonId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer) {
        Actor actor = requireActor(bearer);
        return service.getProgress(actor.userId(), parseUuid(lessonId, "lessonId"));
    }

    @GetMapping("/progress/me")
    public PageResult<ListeningProgress> myProgress(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer,
            @RequestParam(defaultValue = "0") int page) {
        Actor actor = requireActor(bearer);
        return service.myProgress(actor.userId(), page);
    }

    @GetMapping("/lessons/{lessonId}/notes")
    public List<ListeningNote> listNotes(
            @PathVariable String lessonId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer) {
        Actor actor = requireActor(bearer);
        return service.listNotes(actor.userId(), parseUuid(lessonId, "lessonId"));
    }

    @PostMapping("/lessons/{lessonId}/notes")
    public ResponseEntity<ListeningNote> createNote(
            @PathVariable String lessonId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer,
            @RequestBody CreateNoteRequest body) {
        Actor actor = requireWriteActor(bearer);
        ListeningNote created = service.createNote(
                actor.userId(),
                parseUuid(lessonId, "lessonId"),
                body.positionMs(),
                body.body());
        return ResponseEntity.status(201).body(created);
    }

    @PutMapping("/notes/{noteId}")
    public ListeningNote updateNote(
            @PathVariable String noteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer,
            @RequestBody UpdateNoteRequest body) {
        Actor actor = requireWriteActor(bearer);
        long version = parseVersion(body.version());
        return service.updateNote(
                actor.userId(),
                parseUuid(noteId, "noteId"),
                version,
                body.positionMs(),
                body.body());
    }

    @DeleteMapping("/notes/{noteId}")
    public ResponseEntity<Void> deleteNote(
            @PathVariable String noteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String bearer) {
        Actor actor = requireWriteActor(bearer);
        service.deleteNote(actor.userId(), parseUuid(noteId, "noteId"));
        return ResponseEntity.noContent().build();
    }

    private Actor requireActor(String bearer) {
        try {
            return identity.actor(bearer);
        } catch (ResponseStatusException e) {
            throw ListeningException.unauthorized("Authentication is required");
        }
    }

    private Actor requireWriteActor(String bearer) {
        Actor actor = requireActor(bearer);
        if (!actor.can("interaction:write")) {
            throw ListeningException.forbidden("Missing permission interaction:write");
        }
        return actor;
    }

    private static long parseVersion(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            throw ListeningException.validationFailed("version", "version is required and must be an integer");
        }
        long value = node.asLong();
        if (value < 0) {
            throw ListeningException.validationFailed("version", "version must be >= 0");
        }
        return value;
    }

    private static UUID parseUuid(String raw, String field) {
        if (raw != null && raw.length() == 36) {
            try {
                UUID parsed = UUID.fromString(raw);
                if (parsed.toString().equalsIgnoreCase(raw)) {
                    return parsed;
                }
            } catch (IllegalArgumentException ignored) {
                // Fall through to validation error below
            }
        }
        throw ListeningException.validationFailed(field, field + " must be a valid UUID");
    }
}
