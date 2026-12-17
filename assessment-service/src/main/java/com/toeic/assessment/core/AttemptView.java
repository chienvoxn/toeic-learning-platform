package com.toeic.assessment.core;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Response model shared between the application service and the REST adapter.
public record AttemptView(
        UUID id,
        UUID quizId,
        String status,
        int total,
        Integer correct,
        OffsetDateTime createdAt,
        List<Question> questions,
        Progress progress,
        Boolean resumable
) {
    public AttemptView(UUID id, UUID quizId, String status, int total, Integer correct,
                       OffsetDateTime createdAt, List<Question> questions) {
        this(id, quizId, status, total, correct, createdAt, questions, null, null);
    }

    public record Progress(int currentPosition, int elapsedSeconds, long clientRevision) {}

    public record Question(
            UUID id,
            Integer position,
            String prompt,
            Map<String, String> choices,
            String selectedChoice,
            Boolean correct,
            String correctChoice,
            String explanation,
            String passageText,
            String audioUrl,
            String imageUrl,
            UUID groupId
    ) {
        @JsonProperty("mediaAccess")
        public String mediaAccess() {
            return audioUrl != null || imageUrl != null ? "AUTH" : null;
        }

        public Question(
                UUID id,
                Integer position,
                String prompt,
                Map<String, String> choices,
                String selectedChoice,
                Boolean correct,
                String explanation,
                String passageText,
                String audioUrl,
                String imageUrl,
                UUID groupId
        ) {
            this(id, position, prompt, choices, selectedChoice, correct, null, explanation, passageText, audioUrl, imageUrl, groupId);
        }

        public Question(
                UUID id,
                Integer position,
                String prompt,
                Map<String, String> choices,
                String selectedChoice,
                Boolean correct,
                String explanation
        ) {
            this(id, position, prompt, choices, selectedChoice, correct, null, explanation, null, null, null, null);
        }
    }
}
