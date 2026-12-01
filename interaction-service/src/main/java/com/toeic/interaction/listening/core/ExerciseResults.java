package com.toeic.interaction.listening.core;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ExerciseResults {
    private ExerciseResults() {}

    public sealed interface Detail permits InProgress, Submitted {}

    public record Prompt(int position, String prompt, Map<String, String> options, Integer startMs, Integer endMs) {}

    public record InProgress(UUID attemptId, String status, Instant expiresAt, int totalQuestions,
                             List<Prompt> questions) implements Detail {}

    public record Start(InProgress attempt, boolean created) {}

    public record Grade(int position, String prompt, Map<String, String> options, Integer startMs, Integer endMs,
                        String chosen, String correctChoice, boolean isCorrect, String explanation) {
        @Override
        public String toString() {
            return "Grade[position=" + position + "]";
        }
    }

    public record Submitted(UUID attemptId, String status, UUID lessonId, String lessonTitle,
                            Instant startedAt, Instant submittedAt, int correctCount, int totalQuestions,
                            BigDecimal scorePercent, List<Grade> questions) implements Detail {}

    public record Summary(UUID attemptId, String status, int correctCount, int totalQuestions,
                          BigDecimal scorePercent, Instant submittedAt) {}

    public record HistoryItem(UUID attemptId, UUID lessonId, String lessonTitle, int correctCount,
                              int totalQuestions, BigDecimal scorePercent, Instant submittedAt) {}

    public record Scope(boolean retainedAttemptsOnly, int maxSubmittedPerLesson) {}

    public record TrendPoint(UUID attemptId, UUID lessonId, String lessonTitle, BigDecimal scorePercent,
                             Instant submittedAt) {}

    public record LessonBest(UUID lessonId, String lessonTitle, BigDecimal bestScorePercent, long retainedAttempts) {}

    public record TopicStats(String topic, long attemptCount, BigDecimal averageScorePercent) {}

    public record LevelStats(String level, long attemptCount, BigDecimal averageScorePercent) {}

    public record Statistics(Scope scope, long attemptCount, long lessonsPracticed, BigDecimal averageScorePercent,
                             List<TrendPoint> trend, List<LessonBest> bestByLesson, List<TopicStats> byTopic,
                             List<LevelStats> byLevel) {}
}
