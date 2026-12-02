package com.toeic.content.listening.entrypoints;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.adapters.security.TokenService.Actor;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.ModerationRepository.ReasonCode;
import com.toeic.content.listening.core.ModerationService;
import com.toeic.content.listening.core.ModerationService.AdminLessonItem;
import com.toeic.content.listening.core.ModerationService.AdminLessonPage;
import com.toeic.content.listening.core.ModerationService.QuotaUpdate;
import com.toeic.content.listening.core.ModerationService.StorageResponse;
import com.toeic.content.listening.core.ModerationService.UserUsageResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(ListeningController.BASE + "/admin")
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class AdminListeningController {
    private final TokenService auth;
    private final ModerationService moderation;

    public AdminListeningController(TokenService auth, ModerationService moderation) {
        this.auth = auth;
        this.moderation = moderation;
    }

    public record TakedownRequest(JsonNode version, String reasonCode, String note) {}
    public record RestoreRequest(JsonNode version) {}

    @GetMapping("/lessons")
    AdminLessonPage listLessons(HttpServletRequest request,
                                @RequestParam(required = false) String scope,
                                @RequestParam(required = false) String status,
                                @RequestParam(required = false) UUID ownerId,
                                @RequestParam(required = false) String q,
                                @RequestParam(defaultValue = "0") int page) {
        requireAdmin(request);
        return moderation.listLessons(scope, status, ownerId, q, page);
    }

    @PostMapping("/lessons/{id}/takedown")
    AdminLessonItem takedown(HttpServletRequest request, @PathVariable UUID id,
                             @RequestBody TakedownRequest body) {
        Actor actor = requireAdmin(request);
        if (body == null) {
            throw validation("body");
        }
        long version = parseVersion(body.version());
        ReasonCode reason = parseReasonCode(body.reasonCode());
        return moderation.takedown(actor.userId(), id, version, reason, body.note());
    }

    @PostMapping("/lessons/{id}/restore")
    AdminLessonItem restore(HttpServletRequest request, @PathVariable UUID id,
                            @RequestBody RestoreRequest body) {
        Actor actor = requireAdmin(request);
        if (body == null) {
            throw validation("body");
        }
        long version = parseVersion(body.version());
        return moderation.restore(actor.userId(), id, version);
    }

    @GetMapping("/users/{userId}/usage")
    UserUsageResponse userUsage(HttpServletRequest request, @PathVariable UUID userId) {
        requireAdmin(request);
        return moderation.getUserUsage(userId);
    }

    @PutMapping("/users/{userId}/quota")
    UserUsageResponse updateQuota(HttpServletRequest request, @PathVariable UUID userId,
                                  @RequestBody JsonNode body) {
        Actor actor = requireAdmin(request);
        if (body == null || !body.isObject()) {
            throw validation("body");
        }
        boolean setMaxVideos = body.has("maxVideos");
        Integer maxVideos = setMaxVideos ? parseNullableInt(body.get("maxVideos"), "maxVideos") : null;
        boolean setMaxFileBytes = body.has("maxFileBytes");
        Long maxFileBytes = setMaxFileBytes ? parseNullableLong(body.get("maxFileBytes"), "maxFileBytes") : null;
        boolean setMaxTotalBytes = body.has("maxTotalBytes");
        Long maxTotalBytes = setMaxTotalBytes ? parseNullableLong(body.get("maxTotalBytes"), "maxTotalBytes") : null;
        return moderation.updateUserQuota(actor.userId(), userId,
                new QuotaUpdate(setMaxVideos, maxVideos, setMaxFileBytes, maxFileBytes, setMaxTotalBytes, maxTotalBytes));
    }

    @GetMapping("/storage")
    StorageResponse storage(HttpServletRequest request) {
        requireAdmin(request);
        return moderation.storageStatus();
    }

    private Actor requireAdmin(HttpServletRequest request) {
        Actor actor = ListeningController.authenticated(auth, request);
        if (!actor.permissions().contains("rbac:manage")) {
            throw new ListeningException(403, "FORBIDDEN", "Missing rbac:manage permission");
        }
        return actor;
    }

    private static long parseVersion(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            throw validation("version");
        }
        long version = node.asLong();
        if (version < 0) {
            throw validation("version");
        }
        return version;
    }

    private static ReasonCode parseReasonCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("reasonCode");
        }
        try {
            return ReasonCode.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            throw validation("reasonCode");
        }
    }

    private static Integer parseNullableInt(JsonNode node, String field) {
        if (node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw validation(field);
        }
        return node.asInt();
    }

    private static Long parseNullableLong(JsonNode node, String field) {
        if (node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw validation(field);
        }
        return node.asLong();
    }

    private static ListeningException validation(String field) {
        return new ListeningException(400, "VALIDATION_FAILED", "Invalid request field", Map.of("field", field));
    }
}
