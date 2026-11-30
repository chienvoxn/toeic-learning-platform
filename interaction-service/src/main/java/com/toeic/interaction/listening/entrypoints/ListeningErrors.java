package com.toeic.interaction.listening.entrypoints;

import com.toeic.interaction.listening.core.ListeningException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(basePackageClasses = ListeningController.class)
public final class ListeningErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ListeningErrors.class);

    public record ErrorBody(String code, String message, Map<String, ?> details) {}

    @ExceptionHandler(ListeningException.class)
    ResponseEntity<ErrorBody> listening(ListeningException error) {
        return ResponseEntity.status(error.status())
                .body(new ErrorBody(error.code(), error.getMessage(), error.details()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalidBody(MethodArgumentNotValidException error) {
        var invalid = error.getBindingResult().getFieldError();
        return invalid(invalid == null ? "body" : invalid.getField());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorBody> invalidArgument(MethodArgumentTypeMismatchException error) {
        return invalid(error.getName());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ErrorBody> missingParam(MissingServletRequestParameterException error) {
        return invalid(error.getParameterName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadable() {
        return invalid("body");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> unsupportedMediaType() {
        return ResponseEntity.status(415)
                .body(new ErrorBody("UNSUPPORTED_MEDIA_TYPE", "Unsupported request media type", null));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorBody> responseStatus(ResponseStatusException error) {
        int status = error.getStatusCode().value();
        String code = switch (status) {
            case 400 -> "VALIDATION_FAILED";
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 503 -> "DEPENDENCY_UNAVAILABLE";
            default -> "ERROR";
        };
        String message = error.getReason() != null ? error.getReason() : "Request failed";
        return ResponseEntity.status(status).body(new ErrorBody(code, message, null));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception error) {
        LOG.error("Unexpected listening endpoint error ({})", error.getClass().getSimpleName());
        return ResponseEntity.status(500)
                .body(new ErrorBody("INTERNAL_ERROR", "Unexpected server error", null));
    }

    private ResponseEntity<ErrorBody> invalid(String field) {
        return listening(ListeningException.validationFailed(field, "Invalid request field"));
    }
}
