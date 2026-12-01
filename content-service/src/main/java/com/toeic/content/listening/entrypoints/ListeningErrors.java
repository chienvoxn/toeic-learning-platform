package com.toeic.content.listening.entrypoints;

import com.toeic.content.listening.core.ListeningException;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackageClasses = ListeningController.class)
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
public final class ListeningErrors {
    record ErrorBody(String code, String message, Map<String, ?> details) {}

    static ListeningException payloadTooLarge() {
        return new ListeningException(413, "PAYLOAD_TOO_LARGE", "Listening exercise request is too large");
    }

    @ExceptionHandler(ListeningException.class)
    ResponseEntity<ErrorBody> listening(ListeningException error) {
        return ResponseEntity.status(error.status()).body(new ErrorBody(error.code(), error.getMessage(), error.details()));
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

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadable() {
        return invalid("body");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> unsupported() {
        return listening(new ListeningException(415, "UNSUPPORTED_MEDIA_TYPE", "Unsupported request media type"));
    }

    private ResponseEntity<ErrorBody> invalid(String field) {
        return listening(new ListeningException(400, "VALIDATION_FAILED", "Invalid request field", Map.of("field", field)));
    }
}
