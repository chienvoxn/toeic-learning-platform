package com.toeic.content.importing.examschema;

public record ExamValidationLimits(
        int maxQuestionsPerQuiz,
        int maxQuestionsPerPackage,
        int maxJsonFileBytes,
        int maxErrorsInReport,
        int maxMessageLength
) {
    public ExamValidationLimits {
        if (maxQuestionsPerQuiz <= 0 || maxQuestionsPerPackage <= 0 || maxJsonFileBytes <= 0
                || maxErrorsInReport <= 0 || maxMessageLength <= 0) {
            throw new IllegalArgumentException("All limits must be positive");
        }
    }

    public static ExamValidationLimits defaults() {
        return new ExamValidationLimits(
                500,
                5000,
                5 * 1024 * 1024,
                200,
                240
        );
    }
}
