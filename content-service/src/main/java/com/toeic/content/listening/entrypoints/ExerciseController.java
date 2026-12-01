package com.toeic.content.listening.entrypoints;

import static com.toeic.content.listening.core.LessonService.invalid;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.core.ExerciseQuestion;
import com.toeic.content.listening.core.ExerciseService;
import com.toeic.content.listening.core.ListeningException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@RestController
@RequestMapping(ListeningController.BASE)
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class ExerciseController {
    static final String EXERCISES_PATH = "/lessons/{id}/exercises";
    private static final int MAX_BODY_BYTES = 256 * 1024;

    private final TokenService auth;
    private final ExerciseService exercises;
    private final ObjectReader json;
    private final byte[] serviceKey;

    public ExerciseController(TokenService auth, ExerciseService exercises, ObjectMapper mapper,
                              @Value("${services.internal-key:}") String serviceKey) {
        this.auth = auth;
        this.exercises = exercises;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.serviceKey = serviceKey.isBlank() ? new byte[0] : serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping(EXERCISES_PATH)
    ExerciseService.Exercises get(HttpServletRequest request, HttpServletResponse response, @PathVariable String id) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var actor = ListeningController.authenticated(auth, request);
        return exercises.get(actor.userId(), LessonController.uuid(id, "id"),
                actor.permissions().contains("content:write"));
    }

    @PutMapping(EXERCISES_PATH)
    ExerciseService.Exercises replace(HttpServletRequest request, HttpServletResponse response, @PathVariable String id) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var actor = ListeningController.authenticated(auth, request);
        return exercises.replace(actor.userId(), LessonController.uuid(id, "id"),
                actor.permissions().contains("content:write"),
                () -> replacement(request));
    }

    @GetMapping("/internal/lessons/{id}/exercise-snapshot")
    ExerciseService.Snapshot snapshot(HttpServletResponse response, @PathVariable String id,
                                     @RequestHeader(name = "X-Service-Key", required = false) String supplied) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (serviceKey.length == 0 || supplied == null
                || !MessageDigest.isEqual(serviceKey, supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ListeningException(403, "FORBIDDEN", "Internal service authentication is required");
        }
        return exercises.snapshot(LessonController.uuid(id, "id"));
    }

    private ExerciseService.Replacement replacement(HttpServletRequest request) {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            throw ListeningErrors.payloadTooLarge();
        }
        JsonNode body;
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw ListeningErrors.payloadTooLarge();
            }
            body = json.readTree(bytes);
        } catch (IOException | JacksonException e) {
            throw invalid("body");
        }
        if (body == null || !body.isObject()) {
            throw invalid("body");
        }
        JsonNode version = body.path("version");
        if (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 0) {
            throw invalid("version");
        }
        JsonNode questions = body.path("questions");
        if (!questions.isArray()) {
            throw invalid("questions");
        }
        return new ExerciseService.Replacement(version.asLong(), () -> questions(questions));
    }

    private static List<ExerciseQuestion> questions(JsonNode nodes) {
        if (nodes.size() > ExerciseQuestion.MAX_QUESTIONS) {
            throw invalid("questions");
        }
        List<ExerciseQuestion> questions = new ArrayList<>(nodes.size());
        for (JsonNode node : nodes) {
            if (!node.isObject()) {
                throw invalid("questions");
            }
            Integer position = integer(node, "position");
            if (position == null) {
                throw invalid("position");
            }
            JsonNode options = node.path("options");
            String d = text(options, "D", "options.D");
            if (!options.isObject() || options.size() != (d == null ? 3 : 4)) {
                throw invalid("options");
            }
            var choices = new ExerciseQuestion.Options(text(options, "A", "options.A"),
                    text(options, "B", "options.B"), text(options, "C", "options.C"), d);
            questions.add(ExerciseQuestion.create(position, text(node, "prompt", "prompt"), choices,
                    text(node, "correctChoice", "correctChoice"), text(node, "explanation", "explanation"),
                    integer(node, "startMs"), integer(node, "endMs")));
        }
        return questions;
    }

    private static String text(JsonNode object, String key, String field) {
        JsonNode value = object.path(key);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid(field);
        }
        return value.asText();
    }

    private static Integer integer(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid(field);
        }
        return value.asInt();
    }
}
