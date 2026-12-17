package com.toeic.vocabulary.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VocabularyApplicationServiceTest {

    @Mock private DeckStore deckStore;
    @Mock private FlashcardStore flashcardStore;
    @Mock private ProgressStore progressStore;
    @Mock private ReviewLogStore reviewLogStore;
    @Mock private AdvisoryLockManager advisoryLockManager;
    @Mock private SavedCardStore savedCardStore;

    private VocabularyApplicationService service;
    private Clock fixedClock;
    private Instant now;

    private final UUID learnerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID deckId = UUID.fromString("a1111111-1111-4111-8111-111111111101");
    private final UUID cardId = UUID.fromString("c1111111-1111-4111-8111-111111111001");
    private final UUID requestId = UUID.fromString("9f8b7c6d-5e4a-4321-8765-1234567890ab");

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-11-29T00:00:00Z");
        fixedClock = Clock.fixed(now, ZoneOffset.UTC);
        service = new VocabularyApplicationService(
                deckStore, flashcardStore, progressStore, reviewLogStore, advisoryLockManager, fixedClock, mock(ReviewOutbox.class), savedCardStore
        );
    }

    @Test
    @DisplayName("Submit review for NEW card (expectedVersion=0): acquires advisory lock, saves progress & log")
    void submitReviewNewCardSuccess() {
        Flashcard flashcard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.",
                "đàm phán", "We negotiate.", "Chúng tôi đàm phán.", "Tip", now);
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(flashcard));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(true)));

        LearnerCardProgress stub = LearnerCardProgress.createInitialStub(UUID.randomUUID(), learnerId, cardId, now);
        when(progressStore.lockByLearnerAndCard(learnerId, cardId)).thenReturn(Optional.of(stub));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 0L
        );

        VocabularyViews.SubmitReviewResponse response = service.submitReview(learnerId, request);

        assertNotNull(response);
        assertEquals(cardId, response.cardId());
        assertEquals(ReviewRating.GOOD, response.rating());
        assertEquals(CardLearningState.NEW, response.previousState());
        assertEquals(CardLearningState.REVIEW, response.newState());
        assertEquals(1, response.intervalDays());
        assertEquals(1L, response.version());
        assertFalse(response.idempotentReplay());

        verify(advisoryLockManager).acquireTransactionAdvisoryLock(learnerId + ":" + requestId);
        verify(progressStore).insertStubIfAbsent(any(), eq(learnerId), eq(cardId), eq(now));
        verify(progressStore).save(stub);
        verify(reviewLogStore).save(any(ReviewLog.class));
    }

    @Test
    @DisplayName("Historical replay matches the original response with the post-lock, microsecond review timestamp")
    void submitReviewThenReplayUsesPersistedPostLockTimestamp() {
        Instant beforeLock = now.plusNanos(987);
        Instant afterLock = now.plusSeconds(2).plusNanos(123_456_789);
        Instant expectedReviewedAt = Instant.parse("2026-11-29T00:00:02.123456Z");
        AtomicReference<Instant> currentTime = new AtomicReference<>(beforeLock);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(invocation -> currentTime.get());
        service = new VocabularyApplicationService(
                deckStore, flashcardStore, progressStore, reviewLogStore, advisoryLockManager, clock, mock(ReviewOutbox.class), savedCardStore
        );

        Flashcard card = new Flashcard(cardId, deckId, 1, "negotiate", "", "v.",
                "đàm phán", "", "", "", now);
        LearnerCardProgress stub = LearnerCardProgress.createInitialStub(UUID.randomUUID(), learnerId, cardId, now);
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(card));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(true)));
        when(progressStore.lockByLearnerAndCard(learnerId, cardId)).thenAnswer(invocation -> {
            currentTime.set(afterLock);
            return Optional.of(stub);
        });
        AtomicReference<ReviewLog> savedLog = new AtomicReference<>();
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId))
                .thenAnswer(invocation -> Optional.ofNullable(savedLog.get()));
        when(reviewLogStore.save(any(ReviewLog.class))).thenAnswer(invocation -> {
            ReviewLog log = invocation.getArgument(0);
            savedLog.set(log);
            return log;
        });

        var request = new VocabularyViews.SubmitReviewRequest(requestId, cardId, ReviewRating.GOOD, 0L);
        var original = service.submitReview(learnerId, request);
        currentTime.set(afterLock.plusSeconds(60));
        var replay = service.submitReview(learnerId, request);

        verify(progressStore).insertStubIfAbsent(any(), eq(learnerId), eq(cardId), eq(beforeLock));
        verify(reviewLogStore, times(1)).save(any(ReviewLog.class));
        assertEquals(expectedReviewedAt, savedLog.get().getReviewedAt());
        assertEquals(expectedReviewedAt, original.reviewedAt());
        assertFalse(original.idempotentReplay());
        assertTrue(replay.idempotentReplay());
        assertThat(replay).usingRecursiveComparison().ignoringFields("idempotentReplay").isEqualTo(original);
    }

    @Test
    @DisplayName("Idempotent replay: identical payload returns stored result with idempotentReplay=true")
    void submitReviewIdempotentReplay() {
        ReviewLog storedLog = new ReviewLog(
                UUID.randomUUID(), requestId, learnerId, cardId, deckId,
                ReviewRating.GOOD, (short) 4, CardLearningState.NEW, CardLearningState.REVIEW,
                0, 1, 86400L, new BigDecimal("2.50"), new BigDecimal("2.50"),
                1, 0, 0, now.plusSeconds(86400), now, 1L, "SM2-TOEIC-v1"
        );
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.of(storedLog));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 0L // version was 0, resulting log version is 1
        );

        VocabularyViews.SubmitReviewResponse response = service.submitReview(learnerId, request);

        assertNotNull(response);
        assertTrue(response.idempotentReplay());
        assertEquals(storedLog.getReviewId(), response.reviewId());
        assertEquals(ReviewRating.GOOD, response.rating());
        assertEquals(1L, response.version());

        verify(advisoryLockManager).acquireTransactionAdvisoryLock(learnerId + ":" + requestId);
        verifyNoInteractions(flashcardStore);
        verify(progressStore, never()).save(any());
    }

    @Test
    @DisplayName("Duplicate requestId with mismatched rating throws RequestIdPayloadMismatchException")
    void submitReviewPayloadMismatchRating() {
        ReviewLog storedLog = new ReviewLog(
                UUID.randomUUID(), requestId, learnerId, cardId, deckId,
                ReviewRating.GOOD, (short) 4, CardLearningState.NEW, CardLearningState.REVIEW,
                0, 1, 86400L, new BigDecimal("2.50"), new BigDecimal("2.50"),
                1, 0, 0, now.plusSeconds(86400), now, 1L, "SM2-TOEIC-v1"
        );
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.of(storedLog));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.EASY, 0L // Different rating!
        );

        assertThrows(RequestIdPayloadMismatchException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Duplicate requestId with mismatched cardId throws RequestIdPayloadMismatchException")
    void submitReviewPayloadMismatchCard() {
        ReviewLog storedLog = new ReviewLog(
                UUID.randomUUID(), requestId, learnerId, cardId, deckId,
                ReviewRating.GOOD, (short) 4, CardLearningState.NEW, CardLearningState.REVIEW,
                0, 1, 86400L, new BigDecimal("2.50"), new BigDecimal("2.50"),
                1, 0, 0, now.plusSeconds(86400), now, 1L, "SM2-TOEIC-v1"
        );
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.of(storedLog));

        UUID differentCardId = UUID.randomUUID();
        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, differentCardId, ReviewRating.GOOD, 0L
        );

        assertThrows(RequestIdPayloadMismatchException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Stale version: expectedVersion mismatch throws StaleVersionException")
    void submitReviewStaleVersion() {
        Flashcard flashcard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.",
                "đàm phán", "We negotiate.", "Chúng tôi đàm phán.", "Tip", now);
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(flashcard));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(true)));

        // DB progress currently has version = 2
        LearnerCardProgress existingProgress = new LearnerCardProgress(
                UUID.randomUUID(), learnerId, cardId, CardLearningState.REVIEW,
                new BigDecimal("2.50"), 3, 2, 0, now.minusSeconds(100), now.minusSeconds(1000), 2, 0, ReviewRating.GOOD, 2L
        );
        when(progressStore.lockByLearnerAndCard(learnerId, cardId)).thenReturn(Optional.of(existingProgress));

        // Client submitted expectedVersion = 1 (stale!)
        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 1L
        );

        assertThrows(StaleVersionException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Early rating: existing card with dueAt in the future throws CardNotDueException")
    void submitReviewExistingCardNotDue() {
        Flashcard flashcard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.",
                "đàm phán", "We negotiate.", "Chúng tôi đàm phán.", "Tip", now);
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(flashcard));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(true)));

        // DB progress has dueAt = now + 1 hour, version = 1
        LearnerCardProgress existingProgress = new LearnerCardProgress(
                UUID.randomUUID(), learnerId, cardId, CardLearningState.REVIEW,
                new BigDecimal("2.50"), 1, 1, 0, now.plusSeconds(3600), now.minusSeconds(100), 1, 0, ReviewRating.GOOD, 1L
        );
        when(progressStore.lockByLearnerAndCard(learnerId, cardId)).thenReturn(Optional.of(existingProgress));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 1L
        );

        assertThrows(CardNotDueException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Due eligibility: existing card where dueAt == now succeeds")
    void submitReviewExistingCardDueAtExactNowSucceeds() {
        Flashcard flashcard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.",
                "đàm phán", "We negotiate.", "Chúng tôi đàm phán.", "Tip", now);
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(flashcard));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(true)));

        // DB progress has dueAt == exact now
        LearnerCardProgress existingProgress = new LearnerCardProgress(
                UUID.randomUUID(), learnerId, cardId, CardLearningState.REVIEW,
                new BigDecimal("2.50"), 1, 1, 0, now, now.minusSeconds(86400), 1, 0, ReviewRating.GOOD, 1L
        );
        when(progressStore.lockByLearnerAndCard(learnerId, cardId)).thenReturn(Optional.of(existingProgress));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 1L
        );

        VocabularyViews.SubmitReviewResponse response = service.submitReview(learnerId, request);
        assertNotNull(response);
        assertEquals(2L, response.version());
        assertFalse(response.idempotentReplay());
    }

    @Test
    @DisplayName("Missing card throws CardNotFoundException")
    void submitReviewCardNotFound() {
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.empty());

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 0L
        );

        assertThrows(CardNotFoundException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Unpublished deck throws DECK_UNAVAILABLE")
    void submitReviewUnpublishedDeck() {
        Flashcard flashcard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.",
                "đàm phán", "We negotiate.", "Chúng tôi đàm phán.", "Tip", now);
        when(reviewLogStore.findByLearnerIdAndRequestId(learnerId, requestId)).thenReturn(Optional.empty());
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(flashcard));
        when(deckStore.lockForStudy(learnerId, cardId)).thenReturn(Optional.of(studyDeck(false)));

        VocabularyViews.SubmitReviewRequest request = new VocabularyViews.SubmitReviewRequest(
                requestId, cardId, ReviewRating.GOOD, 0L
        );

        assertThrows(DeckOperationException.class, () -> service.submitReview(learnerId, request));
    }

    @Test
    @DisplayName("Study queue prioritizes due cards before new cards and caps at limit")
    void getStudyQueuePrioritization() {
        Deck deck = new Deck(deckId, "business-contracts", "Business & Contracts", "Desc", "BUSINESS", "B1", true, 1, now);
        when(deckStore.findById(deckId)).thenReturn(Optional.of(deck));
        when(progressStore.countDueCards(learnerId, deckId, now)).thenReturn(1);
        when(progressStore.countNewCards(learnerId, deckId)).thenReturn(1);

        LearnerCardProgress dueProgress = new LearnerCardProgress(
                UUID.randomUUID(), learnerId, cardId, CardLearningState.REVIEW,
                new BigDecimal("2.50"), 1, 1, 0, now.minusSeconds(10), now.minusSeconds(86400), 1, 0, ReviewRating.GOOD, 1L
        );
        when(progressStore.findDueProgress(learnerId, deckId, now, 20)).thenReturn(List.of(dueProgress));

        Flashcard dueCard = new Flashcard(cardId, deckId, 1, "negotiate", "/nɪˈɡoʊ.ʃi.eɪt/", "v.", "đàm phán", "En", "Vi", "Tip", now);
        when(flashcardStore.findById(cardId)).thenReturn(Optional.of(dueCard));

        UUID newCardId = UUID.randomUUID();
        Flashcard newCard = new Flashcard(newCardId, deckId, 2, "obligated", "/ˈɑː.blɪ.ɡeɪ.tɪd/", "adj.", "bắt buộc", "En", "Vi", "Tip", now);
        when(progressStore.findNewFlashcards(learnerId, deckId, 19)).thenReturn(List.of(newCard));

        VocabularyViews.StudyQueueView queue = service.getStudyQueue(true, learnerId, deckId, 20);

        assertNotNull(queue);
        assertEquals(1, queue.dueCountTotal());
        assertEquals(1, queue.newCountTotal());
        assertEquals(2, queue.cards().size());

        // First item MUST be the due card
        assertEquals(cardId, queue.cards().get(0).cardId());
        assertEquals(CardLearningState.REVIEW, queue.cards().get(0).currentState());

        // Second item MUST be the new card
        assertEquals(newCardId, queue.cards().get(1).cardId());
        assertEquals(CardLearningState.NEW, queue.cards().get(1).currentState());
        assertEquals(0L, queue.cards().get(1).version());
    }

    @Test
    @DisplayName("Global learner progress strictly satisfies partition invariant: newCards + learningCards + reviewCards == totalCards")
    void getLearnerProgressPartitionInvariant() {
        Deck deck1 = new Deck(deckId, "business-contracts", "Business & Contracts", "Desc", "BUSINESS", "B1", true, 1, now);
        when(deckStore.findPublishedDecks(null)).thenReturn(List.of(deck1));
        when(flashcardStore.countTotalPublished()).thenReturn(20);

        Flashcard card1 = new Flashcard(cardId, deckId, 1, "word1", "ipa", "n.", "m1", "e1", "v1", "t1", now);
        List<Flashcard> cards = new java.util.ArrayList<>(List.of(card1));
        for (int position = 2; position <= 20; position++) {
            cards.add(new Flashcard(UUID.randomUUID(), deckId, position, "word", "ipa", "n.",
                    "meaning", "example", "translation", null, now));
        }
        when(flashcardStore.findByDeckIdOrderByPosition(deckId)).thenReturn(cards);

        LearnerCardProgress p1 = new LearnerCardProgress(
                UUID.randomUUID(), learnerId, cardId, CardLearningState.REVIEW,
                new BigDecimal("2.50"), 7, 3, 0, now.minusSeconds(10), now, 3, 0, ReviewRating.GOOD, 3L
        );
        when(progressStore.findByLearnerIdAndCardIds(eq(learnerId), anyList())).thenReturn(Map.of(cardId, p1));

        when(reviewLogStore.countDistinctCardsReviewedToday(eq(learnerId), any(), any())).thenReturn(1);
        when(reviewLogStore.countTotalReviews(learnerId)).thenReturn(3L);
        when(reviewLogStore.countPositiveRecallReviews(learnerId)).thenReturn(3L);

        VocabularyViews.LearnerVocabularyProgressView progressView = service.getLearnerProgress(true, learnerId);

        assertNotNull(progressView);
        assertEquals(20, progressView.totalCards());
        assertEquals(1, progressView.reviewCards());
        assertEquals(0, progressView.learningCards());
        assertEquals(19, progressView.newCards());
        assertEquals(1, progressView.longTermCards());
        assertEquals(1, progressView.dueCards());
        assertEquals(1, progressView.reviewedTodayCards());
        assertEquals(3, progressView.totalReviews());
        assertEquals(new BigDecimal("100.00"), progressView.recallRatingRatePercent());

        // Invariant check
        assertEquals(progressView.totalCards(), progressView.newCards() + progressView.learningCards() + progressView.reviewCards());
    }

    private Deck studyDeck(boolean publiclyVisible) {
        return new Deck(deckId, "study-deck", "Study deck", "", "OFFICE", "B1",
                publiclyVisible, 1, Instant.EPOCH);
    }

}
