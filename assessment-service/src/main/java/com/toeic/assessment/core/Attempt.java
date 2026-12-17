package com.toeic.assessment.core;

import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Aggregate root protecting the state transitions of a practice attempt. */
@Entity
@Table(name = "attempts")
public class Attempt {
    @Id
    UUID attemptId;

    @Column(nullable = false)
    UUID userId;

    UUID quizId;
    UUID testId;
    @Column(columnDefinition = "text")
    String testTitle;
    UUID revisionId;
    Integer revision;
    Integer durationMinutes;
    UUID idempotencyKey;
    String finishReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    List<AttemptView.Section> structure;

    static Attempt structured(UUID userId, ExamSnapshot snapshot, int duration, UUID key,
                              List<AttemptView.Section> sections) {
        var attempt = new Attempt();
        attempt.attemptId = UUID.randomUUID();
        attempt.userId = userId;
        attempt.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        attempt.testId = snapshot.testId();
        attempt.testTitle = snapshot.title();
        attempt.revisionId = snapshot.revisionId();
        attempt.revision = snapshot.revision();
        attempt.durationMinutes = duration;
        attempt.idempotencyKey = key;
        attempt.structure = List.copyOf(sections);
        return attempt;
    }

    List<Integer> parts() {
        return structure.stream().map(AttemptView.Section::part).toList();
    }


    // Existing VARCHAR column remains unchanged; JPA persists the enum name.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    AttemptStatus status = AttemptStatus.IN_PROGRESS;

    @Column(nullable = false)
    OffsetDateTime createdAt;

    Integer currentPosition;
    Integer elapsedSeconds;
    Long progressRevision;
    OffsetDateTime progressUpdatedAt;

    Integer correctCount;
    OffsetDateTime gradedAt;

    protected Attempt() {
    }

    Attempt(UUID quizId, UUID userId) {
        this.attemptId = UUID.randomUUID();
        this.quizId = Objects.requireNonNull(quizId, "quizId");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    OffsetDateTime lastProgressAt() {
        return progressUpdatedAt == null ? createdAt : progressUpdatedAt;
    }

    boolean canResume(OffsetDateTime now, long expiryDays) {
        return status == AttemptStatus.IN_PROGRESS && lastProgressAt().plusDays(expiryDays).isAfter(now);
    }

    AttemptView.Progress progress() {
        return progressRevision == null ? null
                : new AttemptView.Progress(currentPosition, elapsedSeconds, progressRevision);
    }

    void saveProgress(int position, int elapsed, long revision, OffsetDateTime now) {
        currentPosition = position;
        elapsedSeconds = elapsed;
        progressRevision = revision;
        progressUpdatedAt = now;
    }

    boolean isGraded() {
        return status == AttemptStatus.GRADED;
    }

    /** Assign an answer only while the aggregate is in progress. */
    void answer(AttemptQuestion question, String choice) {
        requireInProgress();
        Objects.requireNonNull(question, "question");
        if (!attemptId.equals(question.attemptId)) {
            throw new IllegalArgumentException("Question does not belong to this attempt");
        }
        question.selectChoice(choice);
    }

    /**
     * Complete grading exactly once. Returns false when the attempt was already graded,
     * so the application service can avoid creating a duplicate outbox event.
     */
    boolean grade(List<AttemptQuestion> questions) {
        return grade(questions, false);
    }

    boolean grade(List<AttemptQuestion> questions, boolean timeLimitRequested) {
        if (isGraded()) {
            return false;
        }
        requireInProgress();
        Objects.requireNonNull(questions, "questions");
        for (AttemptQuestion question : questions) {
            if (question == null || !attemptId.equals(question.attemptId)) {
                throw new IllegalArgumentException("Question does not belong to this attempt");
            }
        }
        correctCount = Math.toIntExact(questions.stream().filter(AttemptQuestion::isCorrect).count());
        if (durationMinutes != null) {
            finishReason = timeLimitRequested && elapsedSeconds != null && elapsedSeconds >= durationMinutes * 60
                    ? "TIME_LIMIT" : "MANUAL";
        }
        status = AttemptStatus.GRADED;
        gradedAt = OffsetDateTime.now(ZoneOffset.UTC);
        return true;
    }

    private void requireInProgress() {
        if (status != AttemptStatus.IN_PROGRESS) {
            throw new IllegalStateException("Already graded");
        }
    }
}
