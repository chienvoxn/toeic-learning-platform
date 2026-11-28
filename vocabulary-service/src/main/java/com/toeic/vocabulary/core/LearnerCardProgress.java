package com.toeic.vocabulary.core;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learner_card_progress")
public class LearnerCardProgress {

    @Id
    @Column(name = "progress_id", nullable = false)
    private UUID progressId;

    @Column(name = "learner_id", nullable = false)
    private UUID learnerId;

    @Column(name = "card_id", nullable = false)
    private UUID cardId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private CardLearningState state;

    @Column(name = "ease_factor", nullable = false, precision = 4, scale = 2)
    private BigDecimal easeFactor;

    @Column(name = "interval_days", nullable = false)
    private int intervalDays;

    @Column(name = "repetitions", nullable = false)
    private int repetitions;

    @Column(name = "learning_step", nullable = false)
    private int learningStep;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "last_reviewed_at", nullable = false)
    private Instant lastReviewedAt;

    @Column(name = "review_count", nullable = false)
    private int reviewCount;

    @Column(name = "lapse_count", nullable = false)
    private int lapseCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_rating", length = 10)
    private ReviewRating lastRating;

    // Explicit manual version control (NO JPA @Version annotation)
    @Column(name = "version", nullable = false)
    private Long version;

    protected LearnerCardProgress() {}

    public LearnerCardProgress(UUID progressId, UUID learnerId, UUID cardId, CardLearningState state,
                               BigDecimal easeFactor, int intervalDays, int repetitions, int learningStep,
                               Instant dueAt, Instant lastReviewedAt, int reviewCount, int lapseCount,
                               ReviewRating lastRating, Long version) {
        this.progressId = progressId;
        this.learnerId = learnerId;
        this.cardId = cardId;
        this.state = state;
        this.easeFactor = easeFactor;
        this.intervalDays = intervalDays;
        this.repetitions = repetitions;
        this.learningStep = learningStep;
        this.dueAt = dueAt;
        this.lastReviewedAt = lastReviewedAt;
        this.reviewCount = reviewCount;
        this.lapseCount = lapseCount;
        this.lastRating = lastRating;
        this.version = version;
    }

    public static LearnerCardProgress createInitialStub(UUID progressId, UUID learnerId, UUID cardId, Instant now) {
        return new LearnerCardProgress(
                progressId, learnerId, cardId, CardLearningState.NEW,
                new BigDecimal("2.50"), 0, 0, 0,
                now, now, 0, 0, null, 0L
        );
    }

    public SrsSnapshot toSnapshot() {
        return new SrsSnapshot(state, easeFactor, intervalDays, repetitions, learningStep, lapseCount);
    }

    public void applyScheduleResult(SrsScheduleResult result, ReviewRating rating, Instant reviewedAt) {
        this.state = result.nextState();
        this.easeFactor = result.nextEaseFactor();
        this.intervalDays = result.nextIntervalDays();
        this.repetitions = result.nextRepetitions();
        this.learningStep = result.nextLearningStep();
        this.lapseCount = result.nextLapseCount();
        this.dueAt = result.dueAt();
        this.lastReviewedAt = reviewedAt;
        this.lastRating = rating;
        this.reviewCount = this.reviewCount + 1;
        this.version = this.version + 1L;
    }

    public UUID getProgressId() { return progressId; }
    public UUID getLearnerId() { return learnerId; }
    public UUID getCardId() { return cardId; }
    public CardLearningState getState() { return state; }
    public BigDecimal getEaseFactor() { return easeFactor; }
    public int getIntervalDays() { return intervalDays; }
    public int getRepetitions() { return repetitions; }
    public int getLearningStep() { return learningStep; }
    public Instant getDueAt() { return dueAt; }
    public Instant getLastReviewedAt() { return lastReviewedAt; }
    public int getReviewCount() { return reviewCount; }
    public int getLapseCount() { return lapseCount; }
    public ReviewRating getLastRating() { return lastRating; }
    public Long getVersion() { return version; }
}
