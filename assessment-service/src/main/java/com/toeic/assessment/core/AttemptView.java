package com.toeic.assessment.core;

import com.fasterxml.jackson.annotation.JsonInclude;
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
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Question> questions,
        Progress progress,
        Boolean resumable,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID testId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String testTitle,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer revision,
        @JsonInclude(JsonInclude.Include.NON_NULL) String mode,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> parts,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer totalQuestions,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Section> sections,
        @JsonInclude(JsonInclude.Include.NON_NULL) String finishReason,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<PartResult> breakdown,
        @JsonInclude(JsonInclude.Include.NON_NULL) Score listening,
        @JsonInclude(JsonInclude.Include.NON_NULL) Score reading
) {
    public AttemptView(UUID id, UUID quizId, String status, int total, Integer correct,
                       OffsetDateTime createdAt, List<Question> questions) {
        this(id, quizId, status, total, correct, createdAt, questions, null, null);
    }

    public AttemptView(UUID id, UUID quizId, String status, int total, Integer correct,
                       OffsetDateTime createdAt, List<Question> questions, Progress progress, Boolean resumable) {
        this(id, quizId, status, total, correct, createdAt, questions, progress, resumable,
                null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public record Section(int part, int firstPosition, int lastPosition, List<Group> groups) {}
    public record Group(UUID id, int position, String kind, List<Document> documents, List<UUID> questionIds) {}
    public record Document(UUID id, int position, String kind, String body, String altText,
                           UUID mediaId, String mediaContentType) {}
    public record PartResult(int part, int total, int correct, int answered) {}
    public record Score(int total, int correct) {}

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
            UUID groupId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer part,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer examPosition
    ) {
        public Question(UUID id, Integer position, String prompt, Map<String, String> choices,
                        String selectedChoice, Boolean correct, String correctChoice, String explanation,
                        String passageText, String audioUrl, String imageUrl, UUID groupId) {
            this(id, position, prompt, choices, selectedChoice, correct, correctChoice, explanation,
                    passageText, audioUrl, imageUrl, groupId, null, null);
        }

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
            this(id, position, prompt, choices, selectedChoice, correct, null, explanation, passageText, audioUrl, imageUrl, groupId, null, null);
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
            this(id, position, prompt, choices, selectedChoice, correct, null, explanation, null, null, null, null, null, null);
        }
    }
}
