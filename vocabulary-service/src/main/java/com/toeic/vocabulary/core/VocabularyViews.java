package com.toeic.vocabulary.core;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VocabularyViews {

    private VocabularyViews() {}

    public record SaveCardRequest(@NotNull UUID cardId) {}

    public record SavedCardView(UUID cardId, UUID savedDeckId, boolean saved) {}

    public record SaveCardResult(SavedCardView card, boolean created) {}

    public enum DeckScope { ALL, PUBLIC, MINE }

    public record DeckMetadata(String title, String description, String category, String cefrLevel,
                               String license, String authorAttribution, String sourceNote, Boolean system) {}

    public record PublishDeckRequest(String license, String authorAttribution, String sourceNote,
                                     Boolean rightsConfirmed) {}

    public record DeckSummaryView(
            UUID deckId,
            String slug,
            String title,
            String description,
            String category,
            String cefrLevel,
            int totalCards,
            int newCards,
            int dueCards,
            int dueNowCards,
            int learningCards,
            int reviewCards,
            int longTermCards,
            int displayOrder,
            boolean isSystemGenerated,
            String ownerType,
            boolean isMine,
            DeckVisibility visibility,
            DeckStatus status,
            long version,
            String license,
            String authorAttribution,
            UUID copiedFromDeckId,
            String removedReasonCode
    ) {}

    public record DeckDetailView(
            DeckSummaryView deck,
            List<FlashcardDetailView> cards
    ) {}

    public record FlashcardDetailView(
            UUID cardId,
            int position,
            String englishWord,
            String ipa,
            String partOfSpeech,
            String vietnameseMeaning,
            String exampleSentenceEn,
            String exampleSentenceVi,
            String toeicTip,
            CardLearningState state,
            int intervalDays,
            int repetitions,
            BigDecimal easeFactor,
            Instant dueAt,
            boolean isDueNow,
            Long version,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Integer contentVersion,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Instant deletedAt
    ) {}

    public record CardInput(
            String englishWord,
            String ipa,
            String partOfSpeech,
            String vietnameseMeaning,
            String exampleSentenceEn,
            String exampleSentenceVi,
            String toeicTip,
            Integer position
    ) {}

    public record ReorderCardsRequest(
            List<UUID> orderedCardIds
    ) {}

    public record IntervalPreviewView(
            String humanLabel,
            long intervalDurationSeconds
    ) {}

    public record LookupCardView(
            UUID cardId,
            UUID deckId,
            String englishWord,
            String ipa,
            String partOfSpeech,
            String vietnameseMeaning,
            String exampleSentenceEn,
            String exampleSentenceVi,
            String toeicTip,
            boolean saved
    ) {}

    public record StudyCardView(
            UUID cardId,
            UUID deckId,
            String deckTitle,
            String category,
            int position,
            String englishWord,
            String ipa,
            String partOfSpeech,
            String vietnameseMeaning,
            String exampleSentenceEn,
            String exampleSentenceVi,
            String toeicTip,
            CardLearningState currentState,
            int intervalDays,
            int repetitions,
            BigDecimal easeFactor,
            Long version,
            Instant dueAt,
            Map<ReviewRating, IntervalPreviewView> intervalPreviews
    ) {}

    public record StudyQueueView(
            Instant generatedAt,
            int dueCountTotal,
            int newCountTotal,
            List<StudyCardView> cards
    ) {}

    public record SubmitReviewRequest(
            @NotNull(message = "requestId is required")
            UUID requestId,

            @NotNull(message = "cardId is required")
            UUID cardId,

            @NotNull(message = "rating is required")
            ReviewRating rating,

            @NotNull(message = "expectedVersion is required")
            @PositiveOrZero(message = "expectedVersion must be non-negative")
            Long expectedVersion
    ) {}

    public record SubmitReviewResponse(
            UUID reviewId,
            UUID requestId,
            UUID cardId,
            ReviewRating rating,
            CardLearningState previousState,
            CardLearningState newState,
            int intervalDays,
            long intervalDurationSeconds,
            String humanIntervalLabel,
            BigDecimal easeFactor,
            int repetitions,
            Instant dueAt,
            Instant reviewedAt,
            Long version,
            boolean idempotentReplay
    ) {}

    public record DeckProgressSummaryView(
            UUID deckId,
            String slug,
            String title,
            String category,
            int totalCards,
            int newCards,
            int learningCards,
            int reviewCards,
            int dueCards,
            int dueNowCards,
            int longTermCards
    ) {}

    public record LearnerVocabularyProgressView(
            Instant asOfUtc,
            int totalCards,
            int newCards,
            int learningCards,
            int reviewCards,
            int dueCards,
            int dueNowCards,
            int longTermCards,
            int reviewedTodayCards,
            int totalReviews,
            BigDecimal recallRatingRatePercent,
            List<DeckProgressSummaryView> decks
    ) {}

    public record ReviewHistoryItemView(
            UUID reviewId,
            UUID cardId,
            UUID deckId,
            String deckTitle,
            String englishWord,
            ReviewRating rating,
            CardLearningState previousState,
            CardLearningState newState,
            int previousIntervalDays,
            int newIntervalDays,
            long intervalDurationSeconds,
            Instant dueAt,
            Instant reviewedAt,
            Long version
    ) {}

    public record ReviewHistoryPageView(
            List<ReviewHistoryItemView> items,
            long total,
            int page,
            int size
    ) {}

    public record ErrorResponse(
            String code,
            String message,
            Object details
    ) {}

    public record AdminOwnerSummary(
            UUID ownerId,
            String ownerDisplayName
    ) {}

    public record AdminDeckSummaryView(
            UUID deckId,
            String slug,
            String title,
            String description,
            String category,
            String cefrLevel,
            String ownerType,
            AdminOwnerSummary owner,
            String visibility,
            String status,
            long version,
            long cardCount,
            String license,
            String authorAttribution,
            Instant removedAt,
            String removedReasonCode,
            String removedNote,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record AdminDeckPageView(
            List<AdminDeckSummaryView> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}

    public record AdminRemoveDeckRequest(
            String reasonCode,
            String note
    ) {}

    public record AdminRestoreDeckRequest(
            String restoreAs,
            String note
    ) {}

    public record DeckAuditEntryView(
            long auditId,
            UUID deckId,
            UUID actorId,
            String actorRole,
            String action,
            String fromStatus,
            String fromVisibility,
            String toStatus,
            String toVisibility,
            String reasonCode,
            String note,
            Instant at
    ) {}

    public record AdminUserUsageView(
            UUID userId,
            long activeDecks,
            long totalCards
    ) {}
}
