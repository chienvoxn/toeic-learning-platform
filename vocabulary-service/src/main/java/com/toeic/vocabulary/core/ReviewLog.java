package com.toeic.vocabulary.core;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "review_logs")
public class ReviewLog {

    @Id
    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "learner_id", nullable = false)
    private UUID learnerId;

    @Column(name = "card_id", nullable = false)
    private UUID cardId;

    @Column(name = "deck_id", nullable = false)
    private UUID deckId;

    @Enumerated(EnumType.STRING)
    @Column(name = "rating", nullable = false, length = 10)
    private ReviewRating rating;

    @Column(name = "quality", nullable = false)
    private short quality;

    @Enumerated(EnumType.STRING)
    @Column(name = "prev_state", nullable = false, length = 20)
    private CardLearningState prevState;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_state", nullable = false, length = 20)
    private CardLearningState newState;

    @Column(name = "prev_interval_days", nullable = false)
    private int prevIntervalDays;

    @Column(name = "new_interval_days", nullable = false)
    private int newIntervalDays;

    @Column(name = "interval_duration_seconds", nullable = false)
    private long intervalDurationSeconds;

    @Column(name = "prev_ease_factor", nullable = false, precision = 4, scale = 2)
    private BigDecimal prevEaseFactor;

    @Column(name = "new_ease_factor", nullable = false, precision = 4, scale = 2)
    private BigDecimal newEaseFactor;

    @Column(name = "repetitions", nullable = false)
    private int repetitions;

    @Column(name = "learning_step", nullable = false)
    private int learningStep;

    @Column(name = "lapse_count", nullable = false)
    private int lapseCount;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "reviewed_at", nullable = false)
    private Instant reviewedAt;

    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "algorithm_version", nullable = false, length = 32)
    private String algorithmVersion;

    protected ReviewLog() {}

    public ReviewLog(UUID reviewId, UUID requestId, UUID learnerId, UUID cardId, UUID deckId,
                     ReviewRating rating, short quality, CardLearningState prevState,
                     CardLearningState newState, int prevIntervalDays, int newIntervalDays,
                     long intervalDurationSeconds, BigDecimal prevEaseFactor, BigDecimal newEaseFactor,
                     int repetitions, int learningStep, int lapseCount, Instant dueAt,
                     Instant reviewedAt, Long version, String algorithmVersion) {
        this.reviewId = reviewId;
        this.requestId = requestId;
        this.learnerId = learnerId;
        this.cardId = cardId;
        this.deckId = deckId;
        this.rating = rating;
        this.quality = quality;
        this.prevState = prevState;
        this.newState = newState;
        this.prevIntervalDays = prevIntervalDays;
        this.newIntervalDays = newIntervalDays;
        this.intervalDurationSeconds = intervalDurationSeconds;
        this.prevEaseFactor = prevEaseFactor;
        this.newEaseFactor = newEaseFactor;
        this.repetitions = repetitions;
        this.learningStep = learningStep;
        this.lapseCount = lapseCount;
        this.dueAt = dueAt;
        this.reviewedAt = reviewedAt;
        this.version = version;
        this.algorithmVersion = algorithmVersion;
    }

    public UUID getReviewId() { return reviewId; }
    public UUID getRequestId() { return requestId; }
    public UUID getLearnerId() { return learnerId; }
    public UUID getCardId() { return cardId; }
    public UUID getDeckId() { return deckId; }
    public ReviewRating getRating() { return rating; }
    public short getQuality() { return quality; }
    public CardLearningState getPrevState() { return prevState; }
    public CardLearningState getNewState() { return newState; }
    public int getPrevIntervalDays() { return prevIntervalDays; }
    public int getNewIntervalDays() { return newIntervalDays; }
    public long getIntervalDurationSeconds() { return intervalDurationSeconds; }
    public BigDecimal getPrevEaseFactor() { return prevEaseFactor; }
    public BigDecimal getNewEaseFactor() { return newEaseFactor; }
    public int getRepetitions() { return repetitions; }
    public int getLearningStep() { return learningStep; }
    public int getLapseCount() { return lapseCount; }
    public Instant getDueAt() { return dueAt; }
    public Instant getReviewedAt() { return reviewedAt; }
    public Long getVersion() { return version; }
    public String getAlgorithmVersion() { return algorithmVersion; }
}
