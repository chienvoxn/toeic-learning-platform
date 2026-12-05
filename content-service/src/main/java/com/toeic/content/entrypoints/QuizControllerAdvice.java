package com.toeic.content.entrypoints;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = QuizController.class)
public class QuizControllerAdvice {

    public record ConflictErrorBody(String code, String message) {}

    @ExceptionHandler(QuizConflictException.class)
    public ResponseEntity<ConflictErrorBody> handleQuizConflict(QuizConflictException ex) {
        var code = ex.code();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore())
                .body(new ConflictErrorBody(code.name(), code.defaultMessage()));
    }
}
