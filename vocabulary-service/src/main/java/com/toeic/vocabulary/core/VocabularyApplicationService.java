package com.toeic.vocabulary.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VocabularyApplicationService {

    private static final int MAX_LOOKUP_WORD_LENGTH = 120;
    private static final Pattern LOOKUP_WORD = Pattern.compile("[a-z]+(?:['-][a-z]+)*");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[\\p{P}\\s]+|[\\p{P}\\s]+$",
            Pattern.UNICODE_CHARACTER_CLASS);

    private final DeckStore deckStore;
    private final FlashcardStore flashcardStore;
    private final ProgressStore progressStore;
    private final ReviewLogStore reviewLogStore;
    private final AdvisoryLockManager advisoryLockManager;
    private final SpacedRepetitionEngine srsEngine;
    private final Clock clock;
    private final ReviewOutbox reviewOutbox;

    public VocabularyApplicationService(DeckStore deckStore,
                                      FlashcardStore flashcardStore,
                                      ProgressStore progressStore,
                                      ReviewLogStore reviewLogStore,
                                      AdvisoryLockManager advisoryLockManager,
                                      Clock clock, ReviewOutbox reviewOutbox) {
        this.deckStore = deckStore;
        this.flashcardStore = flashcardStore;
        this.progressStore = progressStore;
        this.reviewLogStore = reviewLogStore;
        this.advisoryLockManager = advisoryLockManager;
        this.srsEngine = new SpacedRepetitionEngine();
        this.clock = clock;
        this.reviewOutbox = reviewOutbox;
    }

    @Transactional(readOnly = true)
    public VocabularyViews.LookupCardView lookup(String word) {
        if (word == null || word.length() > MAX_LOOKUP_WORD_LENGTH) {
            throw new InvalidLookupWordException();
        }

        String headword = EDGE_PUNCTUATION.matcher(word.strip()).replaceAll("")
                .replace('\u2018', '\'').replace('\u2019', '\'')
                .replace('\u2010', '-').replace('\u2011', '-')
                .replace('\u2012', '-').replace('\u2013', '-').replace('\u2014', '-')
                .toLowerCase(Locale.ROOT);
        if (!LOOKUP_WORD.matcher(headword).matches()) {
            throw new InvalidLookupWordException();
        }

        Flashcard card = flashcardStore.findPublishedByHeadword(headword).orElseThrow(WordNotFoundException::new);
        return new VocabularyViews.LookupCardView(card.getCardId(), card.getDeckId(), card.getEnglishWord(),
                card.getIpa(), card.getPartOfSpeech(), card.getVietnameseMeaning(), card.getExampleSentenceEn(),
                card.getExampleSentenceVi(), card.getToeicTip(), false);
    }

    @Transactional(readOnly = true)
    public List<VocabularyViews.DeckSummaryView> getDeckSummaries(UUID learnerId, String category) {
        Instant now = Instant.now(clock);
        List<Deck> decks = deckStore.findPublishedDecks(category);
        if (decks.isEmpty()) {
            return Collections.emptyList();
        }

        List<VocabularyViews.DeckSummaryView> views = new ArrayList<>(decks.size());
        for (Deck deck : decks) {
            int totalCards = flashcardStore.countByDeckId(deck.getDeckId());
            List<Flashcard> cards = flashcardStore.findByDeckIdOrderByPosition(deck.getDeckId());
            List<UUID> cardIds = cards.stream().map(Flashcard::getCardId).toList();
            Map<UUID, LearnerCardProgress> progressMap = progressStore.findByLearnerIdAndCardIds(learnerId, cardIds);

            int learningCards = 0;
            int reviewCards = 0;
            int longTermCards = 0;
            int dueCards = 0;

            for (LearnerCardProgress p : progressMap.values()) {
                if (p.getState() == CardLearningState.LEARNING || p.getState() == CardLearningState.RELEARNING) {
                    learningCards++;
                } else if (p.getState() == CardLearningState.REVIEW) {
                    reviewCards++;
                    if (p.getIntervalDays() >= 7) {
                        longTermCards++;
                    }
                }
                if (!p.getDueAt().isAfter(now)) {
                    dueCards++;
                }
            }

            int newCards = totalCards - (learningCards + reviewCards);

            views.add(new VocabularyViews.DeckSummaryView(
                    deck.getDeckId(),
                    deck.getSlug(),
                    deck.getTitle(),
                    deck.getDescription(),
                    deck.getCategory(),
                    deck.getCefrLevel(),
                    totalCards,
                    newCards,
                    dueCards,
                    dueCards, // dueNowCards alias
                    learningCards,
                    reviewCards,
                    longTermCards,
                    deck.getDisplayOrder()
            ));
        }
        return views;
    }

    @Transactional(readOnly = true)
    public VocabularyViews.DeckDetailView getDeckDetail(UUID learnerId, UUID deckId) {
        Instant now = Instant.now(clock);
        Deck deck = deckStore.findPublishedDeckById(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));

        List<Flashcard> flashcards = flashcardStore.findByDeckIdOrderByPosition(deckId);
        List<UUID> cardIds = flashcards.stream().map(Flashcard::getCardId).toList();
        Map<UUID, LearnerCardProgress> progressMap = progressStore.findByLearnerIdAndCardIds(learnerId, cardIds);

        int learningCards = 0;
        int reviewCards = 0;
        int longTermCards = 0;
        int dueCards = 0;

        List<VocabularyViews.FlashcardDetailView> cardViews = new ArrayList<>(flashcards.size());
        for (Flashcard f : flashcards) {
            LearnerCardProgress p = progressMap.get(f.getCardId());
            CardLearningState state = (p != null) ? p.getState() : CardLearningState.NEW;
            int intervalDays = (p != null) ? p.getIntervalDays() : 0;
            int repetitions = (p != null) ? p.getRepetitions() : 0;
            BigDecimal easeFactor = (p != null) ? p.getEaseFactor() : SpacedRepetitionEngine.INITIAL_EASE;
            Instant dueAt = (p != null) ? p.getDueAt() : null;
            boolean isDueNow = (p != null) && !p.getDueAt().isAfter(now);
            Long version = (p != null) ? p.getVersion() : 0L;

            if (p != null) {
                if (p.getState() == CardLearningState.LEARNING || p.getState() == CardLearningState.RELEARNING) {
                    learningCards++;
                } else if (p.getState() == CardLearningState.REVIEW) {
                    reviewCards++;
                    if (p.getIntervalDays() >= 7) {
                        longTermCards++;
                    }
                }
                if (isDueNow) {
                    dueCards++;
                }
            }

            cardViews.add(new VocabularyViews.FlashcardDetailView(
                    f.getCardId(),
                    f.getPosition(),
                    f.getEnglishWord(),
                    f.getIpa(),
                    f.getPartOfSpeech(),
                    f.getVietnameseMeaning(),
                    f.getExampleSentenceEn(),
                    f.getExampleSentenceVi(),
                    f.getToeicTip(),
                    state,
                    intervalDays,
                    repetitions,
                    easeFactor,
                    dueAt,
                    isDueNow,
                    version
            ));
        }

        int totalCards = flashcards.size();
        int newCards = totalCards - (learningCards + reviewCards);

        VocabularyViews.DeckSummaryView summary = new VocabularyViews.DeckSummaryView(
                deck.getDeckId(),
                deck.getSlug(),
                deck.getTitle(),
                deck.getDescription(),
                deck.getCategory(),
                deck.getCefrLevel(),
                totalCards,
                newCards,
                dueCards,
                dueCards,
                learningCards,
                reviewCards,
                longTermCards,
                deck.getDisplayOrder()
        );

        return new VocabularyViews.DeckDetailView(summary, cardViews);
    }

    @Transactional(readOnly = true)
    public VocabularyViews.StudyQueueView getStudyQueue(UUID learnerId, UUID deckId, int limit) {
        if (deckId != null && !deckStore.isPublishedDeck(deckId)) {
            throw new DeckNotFoundException("Deck not found: " + deckId);
        }

        Instant now = Instant.now(clock);
        int totalDueCount = progressStore.countDueCards(learnerId, deckId, now);
        int totalNewCount = progressStore.countNewCards(learnerId, deckId);

        List<LearnerCardProgress> dueProgressList = progressStore.findDueProgress(learnerId, deckId, now, limit);
        List<StudyQueueItem> queueItems = new ArrayList<>(limit);

        // Map for caching deck information
        Map<UUID, Deck> deckCache = new HashMap<>();

        // Add due cards
        for (LearnerCardProgress progress : dueProgressList) {
            Flashcard card = flashcardStore.findById(progress.getCardId()).orElse(null);
            if (card != null) {
                Deck d = deckCache.computeIfAbsent(card.getDeckId(), id -> deckStore.findPublishedDeckById(id).orElse(null));
                if (d != null) {
                    queueItems.add(new StudyQueueItem(card, d, progress));
                }
            }
        }

        // Add new cards if remaining capacity in batch
        int remainingLimit = limit - queueItems.size();
        if (remainingLimit > 0) {
            List<Flashcard> newCards = progressStore.findNewFlashcards(learnerId, deckId, remainingLimit);
            for (Flashcard card : newCards) {
                Deck d = deckCache.computeIfAbsent(card.getDeckId(), id -> deckStore.findPublishedDeckById(id).orElse(null));
                if (d != null) {
                    queueItems.add(new StudyQueueItem(card, d, null));
                }
            }
        }

        // Build StudyCardViews with interval previews
        List<VocabularyViews.StudyCardView> cardViews = new ArrayList<>(queueItems.size());
        for (StudyQueueItem item : queueItems) {
            Flashcard f = item.card();
            Deck d = item.deck();
            LearnerCardProgress p = item.progress();

            CardLearningState state = (p != null) ? p.getState() : CardLearningState.NEW;
            int intervalDays = (p != null) ? p.getIntervalDays() : 0;
            int repetitions = (p != null) ? p.getRepetitions() : 0;
            BigDecimal easeFactor = (p != null) ? p.getEaseFactor() : SpacedRepetitionEngine.INITIAL_EASE;
            Long version = (p != null) ? p.getVersion() : 0L;
            SrsSnapshot snapshot = (p != null) ? p.toSnapshot() : SrsSnapshot.initial();

            Map<ReviewRating, VocabularyViews.IntervalPreviewView> previews = new EnumMap<>(ReviewRating.class);
            for (ReviewRating r : ReviewRating.values()) {
                SrsScheduleResult result = srsEngine.schedule(snapshot, r, clock);
                previews.put(r, new VocabularyViews.IntervalPreviewView(result.humanIntervalLabel(), result.intervalDurationSeconds()));
            }

            cardViews.add(new VocabularyViews.StudyCardView(
                    f.getCardId(),
                    d.getDeckId(),
                    d.getTitle(),
                    d.getCategory(),
                    f.getPosition(),
                    f.getEnglishWord(),
                    f.getIpa(),
                    f.getPartOfSpeech(),
                    f.getVietnameseMeaning(),
                    f.getExampleSentenceEn(),
                    f.getExampleSentenceVi(),
                    f.getToeicTip(),
                    state,
                    intervalDays,
                    repetitions,
                    easeFactor,
                    version,
                    previews
            ));
        }

        return new VocabularyViews.StudyQueueView(now, totalDueCount, totalNewCount, cardViews);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VocabularyViews.SubmitReviewResponse submitReview(UUID learnerId, VocabularyViews.SubmitReviewRequest request) {
        Instant now = Instant.now(clock);

        // Step 1: Input already validated via Jakarta annotations

        // Step 2: Acquire transaction-level advisory lock using stable key from learnerId + requestId
        String lockKey = learnerId.toString() + ":" + request.requestId().toString();
        advisoryLockManager.acquireTransactionAdvisoryLock(lockKey);

        // Step 3: Query review_logs by learnerId + requestId
        Optional<ReviewLog> existingLogOpt = reviewLogStore.findByLearnerIdAndRequestId(learnerId, request.requestId());

        // Step 4 & 5: Check existing log for idempotent replay vs payload mismatch
        if (existingLogOpt.isPresent()) {
            ReviewLog log = existingLogOpt.get();
            // Payload identity requires identical cardId, rating, and expectedVersion (which was version - 1L)
            boolean payloadMatches = log.getCardId().equals(request.cardId())
                    && log.getRating() == request.rating()
                    && (log.getVersion() - 1L) == request.expectedVersion();

            if (payloadMatches) {
                // Step 4: Replay original persisted response with idempotentReplay = true
                String humanLabel = humanIntervalLabel(log.getNewIntervalDays(), log.getIntervalDurationSeconds());
                return new VocabularyViews.SubmitReviewResponse(
                        log.getReviewId(),
                        log.getRequestId(),
                        log.getCardId(),
                        log.getRating(),
                        log.getPrevState(),
                        log.getNewState(),
                        log.getNewIntervalDays(),
                        log.getIntervalDurationSeconds(),
                        humanLabel,
                        log.getNewEaseFactor(),
                        log.getRepetitions(),
                        log.getDueAt(),
                        log.getReviewedAt(),
                        log.getVersion(),
                        true
                );
            } else {
                // Step 5: Payload mismatch on reused requestId
                throw new RequestIdPayloadMismatchException(
                        "Duplicate requestId " + request.requestId() + " submitted with mismatched payload."
                );
            }
        }

        // Step 6: Validate card exists and deck is published
        Flashcard flashcard = flashcardStore.findById(request.cardId())
                .orElseThrow(() -> new CardNotFoundException("Card not found: " + request.cardId()));

        if (!deckStore.isPublishedDeck(flashcard.getDeckId())) {
            throw new DeckNotFoundException("Deck is not published: " + flashcard.getDeckId());
        }

        // Step 7: Race-safe insert progress stub if no progress exists yet
        progressStore.insertStubIfAbsent(UUID.randomUUID(), learnerId, request.cardId(), now);

        // Step 8: Acquire row-level pessimistic write lock
        LearnerCardProgress progress = progressStore.lockByLearnerAndCard(learnerId, request.cardId())
                .orElseThrow(() -> new IllegalStateException("Failed to lock progress for card: " + request.cardId()));

        Instant effectiveNow = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);

        // Step 9: Version guard
        if (!request.expectedVersion().equals(progress.getVersion())) {
            throw new StaleVersionException(
                    "Stale version for card " + request.cardId() + ": expected " + request.expectedVersion() + " but was " + progress.getVersion()
            );
        }

        // Step 10: Due eligibility guard for existing cards
        if (progress.getVersion() > 0 && progress.getDueAt().isAfter(effectiveNow)) {
            throw new CardNotDueException(
                    "Card " + request.cardId() + " is not due yet until " + progress.getDueAt()
            );
        }

        // Step 11: Domain calculation and progress update
        boolean wasNew = progress.getVersion() == 0;
        CardLearningState prevState = progress.getState();
        int prevInterval = progress.getIntervalDays();
        BigDecimal prevEf = progress.getEaseFactor();

        SrsScheduleResult result = srsEngine.schedule(progress.toSnapshot(), request.rating(), effectiveNow);
        progress.applyScheduleResult(result, request.rating(), effectiveNow);
        progressStore.save(progress);

        // Step 12: Insert immutable review log snapshot
        UUID reviewId = UUID.randomUUID();
        ReviewLog reviewLog = new ReviewLog(
                reviewId,
                request.requestId(),
                learnerId,
                request.cardId(),
                flashcard.getDeckId(),
                request.rating(),
                (short) request.rating().quality(),
                prevState,
                result.nextState(),
                prevInterval,
                result.nextIntervalDays(),
                result.intervalDurationSeconds(),
                prevEf,
                result.nextEaseFactor(),
                result.nextRepetitions(),
                result.nextLearningStep(),
                result.nextLapseCount(),
                result.dueAt(),
                effectiveNow,
                progress.getVersion(),
                SpacedRepetitionEngine.ALGORITHM_VERSION
        );
        reviewLogStore.save(reviewLog);
        reviewOutbox.append(progress.getProgressId(), ReviewCompletedEvent.from(reviewLog, wasNew));

        // Step 13: Return committed result
        return new VocabularyViews.SubmitReviewResponse(
                reviewId,
                request.requestId(),
                request.cardId(),
                request.rating(),
                prevState,
                result.nextState(),
                result.nextIntervalDays(),
                result.intervalDurationSeconds(),
                result.humanIntervalLabel(),
                result.nextEaseFactor(),
                result.nextRepetitions(),
                result.dueAt(),
                effectiveNow,
                progress.getVersion(),
                false
        );
    }

    @Transactional(readOnly = true)
    public VocabularyViews.LearnerVocabularyProgressView getLearnerProgress(UUID learnerId) {
        Instant now = Instant.now(clock);
        Instant startOfDayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endOfDayUtc = startOfDayUtc.plus(1, ChronoUnit.DAYS);

        int totalCards = flashcardStore.countTotalPublished();
        List<VocabularyViews.DeckSummaryView> deckSummaries = getDeckSummaries(learnerId, null);

        int totalNewCards = 0;
        int totalLearningCards = 0;
        int totalReviewCards = 0;
        int totalDueNowCards = 0;
        int totalLongTermCards = 0;

        List<VocabularyViews.DeckProgressSummaryView> deckProgressList = new ArrayList<>(deckSummaries.size());
        for (VocabularyViews.DeckSummaryView s : deckSummaries) {
            totalNewCards += s.newCards();
            totalLearningCards += s.learningCards();
            totalReviewCards += s.reviewCards();
            totalDueNowCards += s.dueCards();
            totalLongTermCards += s.longTermCards();

            deckProgressList.add(new VocabularyViews.DeckProgressSummaryView(
                    s.deckId(),
                    s.slug(),
                    s.title(),
                    s.category(),
                    s.totalCards(),
                    s.newCards(),
                    s.learningCards(),
                    s.reviewCards(),
                    s.dueCards(),
                    s.dueCards(),
                    s.longTermCards()
            ));
        }

        int reviewedTodayCards = reviewLogStore.countDistinctCardsReviewedToday(learnerId, startOfDayUtc, endOfDayUtc);
        long totalReviews = reviewLogStore.countTotalReviews(learnerId);
        long positiveRecall = reviewLogStore.countPositiveRecallReviews(learnerId);

        BigDecimal recallRatingRatePercent = null;
        if (totalReviews > 0) {
            recallRatingRatePercent = BigDecimal.valueOf(positiveRecall * 100.0 / totalReviews)
                    .setScale(2, RoundingMode.HALF_UP);
        }

        return new VocabularyViews.LearnerVocabularyProgressView(
                now,
                totalCards,
                totalNewCards,
                totalLearningCards,
                totalReviewCards,
                totalDueNowCards,
                totalDueNowCards, // dueNowCards alias
                totalLongTermCards,
                reviewedTodayCards,
                (int) totalReviews,
                recallRatingRatePercent,
                deckProgressList
        );
    }

    @Transactional(readOnly = true)
    public VocabularyViews.ReviewHistoryPageView getReviewHistory(UUID learnerId, UUID deckId, int page, int size) {
        if (deckId != null && !deckStore.isPublishedDeck(deckId)) {
            throw new DeckNotFoundException("Deck not found: " + deckId);
        }

        long total = reviewLogStore.countHistory(learnerId, deckId);
        if (total == 0) {
            return new VocabularyViews.ReviewHistoryPageView(Collections.emptyList(), 0, page, size);
        }

        List<ReviewLog> logs = reviewLogStore.findHistory(learnerId, deckId, page, size);
        Map<UUID, String> wordCache = new HashMap<>();
        Map<UUID, String> deckTitleCache = new HashMap<>();

        List<VocabularyViews.ReviewHistoryItemView> items = new ArrayList<>(logs.size());
        for (ReviewLog log : logs) {
            String word = wordCache.computeIfAbsent(log.getCardId(), id ->
                    flashcardStore.findById(id).map(Flashcard::getEnglishWord).orElse("Unknown"));
            String deckTitle = deckTitleCache.computeIfAbsent(log.getDeckId(), id ->
                    deckStore.findPublishedDeckById(id).map(Deck::getTitle).orElse("Unknown"));

            items.add(new VocabularyViews.ReviewHistoryItemView(
                    log.getReviewId(),
                    log.getCardId(),
                    log.getDeckId(),
                    deckTitle,
                    word,
                    log.getRating(),
                    log.getPrevState(),
                    log.getNewState(),
                    log.getPrevIntervalDays(),
                    log.getNewIntervalDays(),
                    log.getIntervalDurationSeconds(),
                    log.getDueAt(),
                    log.getReviewedAt(),
                    log.getVersion()
            ));
        }

        return new VocabularyViews.ReviewHistoryPageView(items, total, page, size);
    }

    private String humanIntervalLabel(int intervalDays, long durationSeconds) {
        if (intervalDays == 0 || durationSeconds == 600L) {
            return "10 phút";
        }
        return intervalDays + " ngày";
    }

    private record StudyQueueItem(Flashcard card, Deck deck, LearnerCardProgress progress) {}
}
