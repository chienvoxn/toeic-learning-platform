package com.toeic.content.importing.service;

import java.util.List;
import java.util.UUID;

public record OwnerPreviewView(
        UUID importId,
        String quizKey,
        int page,
        int pageSize,
        int totalPages,
        int totalQuestions,
        List<QuizInfo> quizzes,
        List<PreviewQuestion> questions,
        boolean noCache
) {
    public OwnerPreviewView {
        quizzes = quizzes == null ? List.of() : List.copyOf(quizzes);
        questions = questions == null ? List.of() : List.copyOf(questions);
        noCache = true;
    }

    public record QuizInfo(
            String quizKey,
            String title,
            int part,
            boolean premium,
            int questionCount
    ) {}

    public record PreviewQuestion(
            String sourceItemId,
            int position,
            String groupKey,
            String prompt,
            List<OptionItem> options,
            String correct,
            Explanation explanation,
            Passage passage
    ) {
        public PreviewQuestion {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    public record OptionItem(String key, String text) {}

    public record Explanation(String vi, String en) {}

    public record Passage(String ref, String text) {}
}
