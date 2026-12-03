package com.toeic.content.importing.examschema;

import java.util.Map;

public record ExamValidationStats(
        int quizCount,
        int totalQuestions,
        Map<Integer, Integer> questionsByPart,
        int part6GroupCount,
        int part7GroupCount,
        int missingExplanationCount,
        int missingViExplanationCount,
        int missingEnExplanationCount
) {
    public ExamValidationStats {
        questionsByPart = questionsByPart == null ? Map.of() : Map.copyOf(questionsByPart);
    }

    public static ExamValidationStats empty() {
        return new ExamValidationStats(0, 0, Map.of(5, 0, 6, 0, 7, 0), 0, 0, 0, 0, 0);
    }
}
