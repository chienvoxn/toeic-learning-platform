package com.toeic.interaction.listening.core;

import com.toeic.interaction.listening.core.ExerciseSnapshotPort.Question;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExerciseRepository {
    enum Status { IN_PROGRESS, SUBMITTED, EXPIRED }

    record Attempt(UUID id, UUID userId, UUID lessonId, long lessonVersion, String lessonTitle,
                   String lessonTopic, String lessonLevel, Status status, int totalQuestions,
                   Integer correctCount, Instant startedAt, Instant expiresAt, Instant submittedAt) {}

    record Answer(Question question, String chosen, Boolean correct) {}

    record StartWindow(long count, Instant oldest) {}

    void lockStart(UUID userId);
    Optional<Attempt> findActive(UUID userId, UUID lessonId);
    Optional<Attempt> findOwned(UUID userId, UUID attemptId, boolean lock);
    boolean expire(UUID id, Instant now);
    StartWindow startWindow(UUID userId, Instant cutoff);
    Optional<UUID> lastSubmittedIdAt(UUID userId, UUID lessonId, Instant submittedAt);
    void insert(Attempt attempt, List<Question> questions);
    List<Answer> answers(UUID attemptId);
    boolean submit(UUID attemptId, Instant now, int correctCount);
    void saveGrades(UUID attemptId, List<Answer> answers);
    void retain(UUID userId, UUID lessonId, int maximum);
    PageResult<Attempt> history(UUID userId, UUID lessonId, int page, int size);
    List<Attempt> submitted(UUID userId);
    int cleanupBatch(Instant now, Instant purgeBefore, int batchSize);
}
