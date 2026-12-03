package com.toeic.content.importing.examschema;

public record ExamValidationIssue(
        String sourceItemId,
        ExamValidationSeverity severity,
        ExamValidationErrorCode code,
        String field,
        String message
) {
}
