package com.toeic.assessment.entrypoints;

import com.toeic.assessment.adapters.http.QuizClient;
import com.toeic.assessment.core.AttemptApplicationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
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

    record Start(@NotNull UUID quizId) {}

    record Answer(@NotNull @Pattern(regexp = "A|B|C|D") String choice) {}

    @PostMapping
    AttemptView start(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @Valid @RequestBody Start input
    ) {
        return application.start(bearer, input.quizId());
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
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        String file;
        try {
            file = application.mediaFile(bearer, id, questionId, role);
        } catch (ResponseStatusException failure) {
            response.setStatus(failure.getStatusCode().value());
            return;
        }
        boolean head = "HEAD".equals(request.getMethod());
        try (var media = quizzes.openMedia(file, head ? "HEAD" : "GET",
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
            @PathVariable UUID id
    ) {
        return application.submit(bearer, id);
    }
}
