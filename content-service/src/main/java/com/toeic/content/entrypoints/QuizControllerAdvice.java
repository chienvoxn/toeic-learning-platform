package com.toeic.content.entrypoints;

import com.toeic.content.media.core.EntitlementUnavailable;
import com.toeic.content.media.entrypoints.QuizMediaReadController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {QuizController.class, QuizMediaReadController.class})
public class QuizControllerAdvice {

    public record ConflictErrorBody(String code, String message) {}

    public record EntitlementErrorBody(String code, String message) {}

    @ExceptionHandler(EntitlementUnavailable.class)
    public ResponseEntity<EntitlementErrorBody> handleEntitlementUnavailable(HttpServletRequest request) {
        var response = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.APPLICATION_JSON);
        if (HttpMethod.HEAD.matches(request.getMethod())) {
            return response.build();
        }
        return response.body(new EntitlementErrorBody(
                "ENTITLEMENT_UNAVAILABLE", "Entitlement service temporarily unavailable"));
    }

    @ExceptionHandler(QuizConflictException.class)
    public ResponseEntity<ConflictErrorBody> handleQuizConflict(QuizConflictException ex) {
        var code = ex.code();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore())
                .body(new ConflictErrorBody(code.name(), code.defaultMessage()));
    }
}
