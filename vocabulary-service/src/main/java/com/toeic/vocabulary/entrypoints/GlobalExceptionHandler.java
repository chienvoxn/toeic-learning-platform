package com.toeic.vocabulary.entrypoints;

import com.toeic.vocabulary.core.*;
import jakarta.validation.ConstraintViolationException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(DeckOperationException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleDeckOperation(DeckOperationException ex) {
        return ResponseEntity.status(ex.status())
                .body(new VocabularyViews.ErrorResponse(ex.code(), ex.getMessage(), ex.details()));
    }

    @ExceptionHandler(DeckNotFoundException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleDeckNotFound(DeckNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new VocabularyViews.ErrorResponse("DECK_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(WordNotFoundException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleWordNotFound(WordNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new VocabularyViews.ErrorResponse("WORD_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(CardNotFoundException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleCardNotFound(CardNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new VocabularyViews.ErrorResponse("CARD_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleNoResourceFound(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new VocabularyViews.ErrorResponse("NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(StaleVersionException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleStaleVersion(StaleVersionException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new VocabularyViews.ErrorResponse("STALE_VERSION", ex.getMessage(), null));
    }

    @ExceptionHandler(SavedCardQuotaException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleSavedCardQuota(SavedCardQuotaException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new VocabularyViews.ErrorResponse("QUOTA_EXCEEDED", ex.getMessage(),
                        Map.of("limit", ex.limit(), "current", ex.current())));
    }

    @ExceptionHandler(CardNotDueException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleCardNotDue(CardNotDueException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new VocabularyViews.ErrorResponse("CARD_NOT_DUE", ex.getMessage(), null));
    }

    @ExceptionHandler(RequestIdPayloadMismatchException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handlePayloadMismatch(RequestIdPayloadMismatchException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new VocabularyViews.ErrorResponse("REQUEST_ID_PAYLOAD_MISMATCH", ex.getMessage(), null));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new VocabularyViews.ErrorResponse("CSV_TOO_LARGE", "CSV file exceeds 1 MiB limit",
                        Map.of("limit", DeckCsvService.MAX_CSV_BYTES)));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(new VocabularyViews.ErrorResponse("UNSUPPORTED_MEDIA_TYPE", ex.getMessage(), null));
    }

    @ExceptionHandler({
            InvalidLookupWordException.class,
            MethodArgumentNotValidException.class,
            ConstraintViolationException.class,
            HandlerMethodValidationException.class,
            MissingServletRequestPartException.class,
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<VocabularyViews.ErrorResponse> handleValidationErrors(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new VocabularyViews.ErrorResponse("VALIDATION_FAILED", "Request validation failed", null));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleResponseStatus(ResponseStatusException ex) {
        String code = switch ((HttpStatus) ex.getStatusCode()) {
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case BAD_REQUEST -> "VALIDATION_FAILED";
            case CONFLICT -> "CONFLICT";
            default -> "INTERNAL_ERROR";
        };
        return ResponseEntity.status(ex.getStatusCode())
                .body(new VocabularyViews.ErrorResponse(code, ex.getReason() != null ? ex.getReason() : ex.getMessage(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<VocabularyViews.ErrorResponse> handleGenericException(Exception ex) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new VocabularyViews.ErrorResponse("INTERNAL_ERROR", "An unexpected error occurred", null));
    }
}
