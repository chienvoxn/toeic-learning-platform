package com.toeic.interaction.listening.entrypoints;

import com.toeic.interaction.adapters.security.IdentityClient;
import com.toeic.interaction.adapters.security.TokenService.Actor;
import com.toeic.interaction.listening.core.ExerciseResults.Detail;
import com.toeic.interaction.listening.core.ExerciseResults.HistoryItem;
import com.toeic.interaction.listening.core.ExerciseResults.InProgress;
import com.toeic.interaction.listening.core.ExerciseResults.Statistics;
import com.toeic.interaction.listening.core.ExerciseResults.Summary;
import com.toeic.interaction.listening.core.ExerciseService;
import com.toeic.interaction.listening.core.ExerciseService.Selection;
import com.toeic.interaction.listening.core.ListeningException;
import com.toeic.interaction.listening.core.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@RestController
@RequestMapping(ExerciseController.BASE)
public class ExerciseController {
    public static final String BASE = ListeningController.BASE + "/exercises";
    private static final int MAX_SUBMIT_BYTES = 16 * 1024;

    private final IdentityClient identity;
    private final ExerciseService exercises;
    private final ObjectReader json;

    public ExerciseController(IdentityClient identity, ExerciseService exercises, ObjectMapper mapper) {
        this.identity = identity;
        this.exercises = exercises;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    @PostMapping("/lessons/{lessonId}/attempts")
    ResponseEntity<InProgress> start(HttpServletRequest request, @PathVariable String lessonId) {
        Actor actor = actor(request);
        UUID parsedLessonId = ListeningController.parseUuid(lessonId, "lessonId");
        requireWrite(actor);
        var result = exercises.start(actor.userId(), parsedLessonId);
        return ResponseEntity.status(result.created() ? 201 : 200).body(result.attempt());
    }

    @GetMapping("/attempts/{attemptId}")
    Detail detail(HttpServletRequest request, @PathVariable String attemptId) {
        UUID userId = userId(request);
        return exercises.detail(userId, ListeningController.parseUuid(attemptId, "attemptId"));
    }

    @PostMapping("/attempts/{attemptId}/submit")
    Summary submit(HttpServletRequest request, @PathVariable String attemptId) {
        Actor actor = actor(request);
        UUID parsedAttemptId = ListeningController.parseUuid(attemptId, "attemptId");
        return exercises.submit(actor.userId(), parsedAttemptId, () -> requireWrite(actor),
                () -> selections(request));
    }

    @GetMapping("/attempts")
    PageResult<HistoryItem> history(HttpServletRequest request) {
        UUID userId = userId(request);
        String lesson = request.getParameter("lessonId");
        UUID lessonId = lesson == null ? null : ListeningController.parseUuid(lesson, "lessonId");
        return exercises.history(userId, lessonId, page(request.getParameter("page")));
    }

    @GetMapping("/stats/me")
    Statistics statistics(HttpServletRequest request) {
        return exercises.statistics(userId(request));
    }

    private Actor actor(HttpServletRequest request) {
        try {
            return identity.actor(request.getHeader(HttpHeaders.AUTHORIZATION));
        } catch (ResponseStatusException e) {
            throw ListeningException.unauthorized("Authentication is required");
        }
    }

    private UUID userId(HttpServletRequest request) {
        return actor(request).userId();
    }

    private static void requireWrite(Actor actor) {
        if (!actor.can("interaction:write")) {
            throw ListeningException.forbidden("Missing permission interaction:write");
        }
    }

    private List<Selection> selections(HttpServletRequest request) {
        if (request.getContentLengthLong() > MAX_SUBMIT_BYTES) {
            throw payloadTooLarge();
        }
        JsonNode body;
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_SUBMIT_BYTES + 1);
            if (bytes.length > MAX_SUBMIT_BYTES) {
                throw payloadTooLarge();
            }
            body = json.readTree(bytes);
        } catch (IOException | JacksonException e) {
            throw invalid("body");
        }
        if (body == null || !body.isObject() || !body.path("answers").isArray()) {
            throw invalid("answers");
        }

        List<Selection> selections = new ArrayList<>();
        for (JsonNode item : body.path("answers")) {
            JsonNode position = item.path("position");
            JsonNode choice = item.path("choice");
            if (!item.isObject() || !position.isIntegralNumber() || (!choice.isNull() && !choice.isTextual())) {
                throw invalid("answers");
            }
            selections.add(new Selection(position.bigIntegerValue(), choice.isNull() ? null : choice.asText()));
        }
        return selections;
    }

    private static int page(String raw) {
        if (raw == null) {
            return 0;
        }
        try {
            int page = Integer.parseInt(raw);
            if (page >= 0) {
                return page;
            }
        } catch (NumberFormatException ignored) {
            // Return the same validation error for any malformed page.
        }
        throw invalid("page");
    }

    private static ListeningException payloadTooLarge() {
        return new ListeningException(413, "PAYLOAD_TOO_LARGE", "Exercise submission exceeds 16 KiB");
    }

    private static ListeningException invalid(String field) {
        return ListeningException.validationFailed(field, "Invalid request field");
    }
}
