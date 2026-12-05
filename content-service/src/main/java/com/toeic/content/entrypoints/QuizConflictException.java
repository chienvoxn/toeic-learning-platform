package com.toeic.content.entrypoints;

public class QuizConflictException extends RuntimeException {

    public enum ConflictCode {
        VERSION_CONFLICT("Quiz version conflict"),
        QUIZ_ALREADY_PUBLISHED("Quiz is already published"),
        PROVENANCE_REVIEW_REQUIRED("Provenance review is required before publishing"),
        PROVENANCE_NOT_APPLICABLE("Quiz does not have provenance metadata"),
        PROVENANCE_SOURCE_UNAVAILABLE("Approved source metadata is unavailable");

        private final String defaultMessage;

        ConflictCode(String defaultMessage) {
            this.defaultMessage = defaultMessage;
        }

        public String defaultMessage() {
            return defaultMessage;
        }
    }

    private final ConflictCode code;

    public QuizConflictException(ConflictCode code) {
        super(code.name());
        this.code = code;
    }

    public ConflictCode code() {
        return code;
    }
}
