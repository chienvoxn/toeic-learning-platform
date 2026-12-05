package com.toeic.content.importing.builder;

/**
 * Thrown when building or self-verifying an Exam Package v1 fails.
 * Error messages must remain safe and never leak question prompts or answers.
 */
public final class ExamPackageBuildException extends RuntimeException {
    public ExamPackageBuildException(String message) {
        super(message);
    }

    public ExamPackageBuildException(String message, Throwable cause) {
        super(message, cause);
    }
}
