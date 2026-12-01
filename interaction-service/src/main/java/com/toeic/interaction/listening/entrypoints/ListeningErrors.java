package com.toeic.interaction.listening.entrypoints;

import com.toeic.interaction.listening.core.ListeningException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice(basePackageClasses = ListeningController.class)
public final class ListeningErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ListeningErrors.class);

    public record ErrorBody(String code, String message, Map<String, ?> details) {}

    @ExceptionHandler(ListeningException.class)
    ResponseEntity<ErrorBody> listening(ListeningException error) {
        var response = ResponseEntity.status(error.status());
        if (error.retryAfter() != null) {
            response.header(HttpHeaders.RETRY_AFTER, error.retryAfter().toString());
        }
        return response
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

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<Void> notAcceptable(HttpMediaTypeNotAcceptableException error) {
        return ResponseEntity.status(406).headers(error.getHeaders()).build();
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

    // Mapping failures may occur before Spring has a controller type for scoped advice.
    @RestControllerAdvice
    public static final class Routing {
        @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
        ResponseEntity<ErrorBody> methodNotAllowed(HttpRequestMethodNotSupportedException error,
                                                  HttpServletRequest request)
                throws HttpRequestMethodNotSupportedException {
            if (!isListeningPath(request)) {
                throw error;
            }
            return ResponseEntity.status(405).headers(error.getHeaders())
                    .body(new ErrorBody("METHOD_NOT_ALLOWED", "HTTP method is not supported for this route", null));
        }

        @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
        ResponseEntity<ErrorBody> notFound(Exception error, HttpServletRequest request) throws Exception {
            if (!isListeningPath(request)) {
                throw error;
            }
            return ResponseEntity.status(404)
                    .body(new ErrorBody("NOT_FOUND", "Route not found", null));
        }

        private static boolean isListeningPath(HttpServletRequest request) {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            return path.equals(ListeningController.BASE) || path.startsWith(ListeningController.BASE + "/");
        }
    }
}
