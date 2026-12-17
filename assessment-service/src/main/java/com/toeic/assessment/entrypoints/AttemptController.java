package com.toeic.assessment.entrypoints;

import com.toeic.assessment.adapters.http.QuizClient;
import com.toeic.assessment.core.AttemptApplicationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import org.springframework.web.server.ResponseStatusException;
import com.toeic.assessment.core.AttemptView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ms/v1/attempts")
class AttemptController {
    private final AttemptApplicationService application;

    private final QuizClient quizzes;

    AttemptController(AttemptApplicationService application, QuizClient quizzes) {
        this.quizzes = quizzes;
        this.application = application;
    }

    record Start(UUID quizId, UUID testId, JsonNode parts, JsonNode durationMinutes) {}

    record Submit(@Pattern(regexp = "MANUAL|TIME_LIMIT") String reason) {}

    private static int integer(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected an integer");
        }
        return value.intValue();
    }

    record Answer(@NotNull @Pattern(regexp = "A|B|C|D") String choice) {}

    @PostMapping
    ResponseEntity<AttemptView> start(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody Start input
    ) {
        if (input.testId() == null && input.quizId() != null && input.parts() == null && input.durationMinutes() == null) {
            return ResponseEntity.ok(application.start(bearer, input.quizId()));
        }
        if (input.quizId() != null || input.testId() == null || input.parts() == null
                || !input.parts().isArray() || input.parts().size() > 7 || key == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid structured attempt request");
        }
        UUID idempotencyKey;
        try {
            idempotencyKey = UUID.fromString(key);
            if (!idempotencyKey.toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        var parts = new ArrayList<Integer>();
        for (JsonNode part : input.parts()) parts.add(integer(part));
        var result = application.startExam(bearer, input.testId(), parts, integer(input.durationMinutes()), idempotencyKey);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.attempt());
    }

    @GetMapping
    List<AttemptView> mine(
            @RequestHeader(value = "Authorization", required = false) String bearer
    ) {
        return application.mine(bearer);
    }

    @GetMapping("/{id}")
    AttemptView get(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id
    ) {
        return application.get(bearer, id);
    }

    @GetMapping("/{id}/questions/{questionId}/media/{role}")
    void media(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id,
            @PathVariable UUID questionId,
            @PathVariable String role,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        stream(request, response, (method, range, ifRange) ->
                quizzes.openMedia(application.mediaFile(bearer, id, questionId, role), method, range, ifRange));
    }

    @GetMapping("/{id}/groups/{groupId}/media/{mediaId}")
    void groupMedia(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id,
            @PathVariable UUID groupId,
            @PathVariable UUID mediaId,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        stream(request, response, (method, range, ifRange) -> {
            application.requireGroupMedia(bearer, id, groupId, mediaId);
            return quizzes.openExamMedia(mediaId, method, range, ifRange);
        });
    }

    @FunctionalInterface
    private interface MediaSource {
        QuizClient.MediaResponse open(String method, String range, String ifRange) throws IOException;
    }

    private static void stream(HttpServletRequest request, HttpServletResponse response, MediaSource source)
            throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        boolean head = "HEAD".equals(request.getMethod());
        try (var media = source.open(head ? "HEAD" : "GET",
                request.getHeader(HttpHeaders.RANGE), request.getHeader(HttpHeaders.IF_RANGE))) {
            int status = media.status();
            if (status != 200 && status != 206 && status != 416) {
                unavailable(response, head);
                return;
            }

            response.setStatus(status);
            for (String header : List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_LENGTH,
                    HttpHeaders.CONTENT_RANGE, HttpHeaders.ACCEPT_RANGES, HttpHeaders.ETAG)) {
                String value = media.connection().getHeaderField(header);
                if (value != null) response.setHeader(header, value);
            }
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline");
            if (!head && status != 416) {
                try (var body = media.connection().getInputStream()) {
                    body.transferTo(response.getOutputStream());
                }
            }
        } catch (ResponseStatusException failure) {
            response.setStatus(failure.getStatusCode().value());
        } catch (IOException | IllegalArgumentException failure) {
            if (response.isCommitted()) throw new IOException("Attempt media stream interrupted");
            unavailable(response, head);
        }
    }

    private static void unavailable(HttpServletResponse response, boolean head) throws IOException {
        response.reset();
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentType("application/json");
        if (!head) response.getWriter().write("{\"code\":\"MEDIA_UNAVAILABLE\"}");
    }

    record Progress(@NotNull Integer currentPosition, @NotNull Integer elapsedSeconds,
                    @NotNull Long clientRevision) {}

    @PutMapping("/{id}/progress")
    AttemptView.Progress progress(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id,
            @Valid @RequestBody Progress input
    ) {
        return application.saveProgress(bearer, id, input.currentPosition(), input.elapsedSeconds(), input.clientRevision());
    }

    @PutMapping("/{id}/answers/{questionId}")
    AttemptView answer(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id,
            @PathVariable UUID questionId,
            @Valid @RequestBody Answer input
    ) {
        return application.answer(bearer, id, questionId, input.choice());
    }

    @PostMapping("/{id}/submit")
    AttemptView submit(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) Submit input
    ) {
        return input == null ? application.submit(bearer, id)
                : application.submit(bearer, id, "TIME_LIMIT".equals(input.reason()));
    }
}
