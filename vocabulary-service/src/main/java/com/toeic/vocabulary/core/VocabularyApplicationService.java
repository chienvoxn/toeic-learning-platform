package com.toeic.vocabulary.core;

import com.toeic.vocabulary.core.DeckAccessPolicy.Actor;
import com.toeic.vocabulary.core.DeckAccessPolicy.Action;
import com.toeic.vocabulary.core.VocabularyViews.DeckScope;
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

    private static final int SAVED_CARD_LIMIT = 1000;
    private static final String SAVED_DECK_SLUG = "saved-cards";
    private static final int MAX_LOOKUP_WORD_LENGTH = 120;
    private static final Pattern LOOKUP_WORD = Pattern.compile("[a-z]+(?:['-][a-z]+)*");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[\\p{P}\\s]+|[\\p{P}\\s]+$",
            Pattern.UNICODE_CHARACTER_CLASS);

    private final DeckAccessPolicy accessPolicy = new DeckAccessPolicy();
    private final DeckStore deckStore;
    private final SavedCardStore savedCardStore;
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
                                      Clock clock, ReviewOutbox reviewOutbox, SavedCardStore savedCardStore) {
        this.deckStore = deckStore;
        this.savedCardStore = savedCardStore;
        this.flashcardStore = flashcardStore;
        this.progressStore = progressStore;
        this.reviewLogStore = reviewLogStore;
        this.advisoryLockManager = advisoryLockManager;
        this.srsEngine = new SpacedRepetitionEngine();
        this.clock = clock;
        this.reviewOutbox = reviewOutbox;
    }

    @Transactional(readOnly = true)
    public VocabularyViews.LookupCardView lookup(UUID learnerId, String word) {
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

        Flashcard card = flashcardStore.findPublishedByHeadword(learnerId, headword).orElseThrow(WordNotFoundException::new);
        return new VocabularyViews.LookupCardView(card.getCardId(), card.getDeckId(), card.getEnglishWord(),
                card.getIpa(), card.getPartOfSpeech(), card.getVietnameseMeaning(), card.getExampleSentenceEn(),
                card.getExampleSentenceVi(), card.getToeicTip(), savedCardStore.isSaved(learnerId, card.getCardId()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VocabularyViews.SaveCardResult saveCard(UUID learnerId, UUID cardId) {
        advisoryLockManager.acquireTransactionAdvisoryLock("saved-cards:" + learnerId);
        if (!savedCardStore.lockPublishedSource(cardId)) {
            throw new CardNotFoundException("Card not found: " + cardId);
        }
        if (savedCardStore.isSaved(learnerId, cardId)) {
            return savedCardResult(cardId, savedCardStore.findDeckId(learnerId).orElseThrow(), false);
        }
        int current = savedCardStore.count(learnerId);
        if (current >= SAVED_CARD_LIMIT) {
            throw new SavedCardQuotaException(SAVED_CARD_LIMIT, current);
        }
        UUID savedDeckId = savedCardStore.getOrCreateDeck(learnerId);
        boolean created = savedCardStore.insert(learnerId, cardId, Instant.now(clock));
        return savedCardResult(cardId, savedDeckId, created);
    }

    private VocabularyViews.SaveCardResult savedCardResult(UUID cardId, UUID deckId, boolean created) {
        return new VocabularyViews.SaveCardResult(new VocabularyViews.SavedCardView(cardId, deckId, true), created);
    }

    @Transactional(readOnly = true)
    public List<VocabularyViews.DeckSummaryView> getDeckSummaries(boolean includeSaved, UUID learnerId, String category) {
        List<VocabularyViews.DeckSummaryView> views = new ArrayList<>(deckStore.findPublishedDecks(category)
                .stream().map(deck -> deckSummary(learnerId, deck)).toList());
        if (includeSaved && (category == null || category.isBlank())) {
            savedCardStore.findDeckId(learnerId).ifPresent(id -> {
                var savedDeck = getSavedDeckDetail(learnerId, id);
                if (!savedDeck.cards().isEmpty()) {
                    views.add(savedDeck.deck());
                }
            });
        }
        return views;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<VocabularyViews.DeckSummaryView> listDecks(Actor actor, String category, DeckScope scope,
                                                          int page, int size) {
        UUID learner = actor.userId();
        List<Deck> selected = deckStore.list(category, scope == DeckScope.PUBLIC ? null : learner,
                scope != DeckScope.MINE, page, size);
        List<VocabularyViews.DeckSummaryView> summaries = new ArrayList<>(
                selected.stream().map(deck -> deckSummary(learner, deck)).toList());
        if (scope == DeckScope.ALL && actor.hasRole("LEARNER") && (category == null || category.isBlank())
                && summaries.size() < size && (page == 0 || !summaries.isEmpty()
                || deckStore.list(category, learner, true, page - 1, size).size() == size)) {
            savedCardStore.findDeckId(learner).ifPresent(id -> {
                var saved = getSavedDeckDetail(learner, id);
                if (!saved.cards().isEmpty()) summaries.add(saved.deck());
            });
        }
        return summaries;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VocabularyViews.DeckDetailView getDeckDetail(Actor actor, UUID deckId) {
        return getDeckDetail(actor, deckId, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VocabularyViews.DeckDetailView getDeckDetail(Actor actor, UUID deckId, boolean includeDeleted) {
        UUID learnerId = actor.userId();
        if (actor.hasRole("LEARNER") && isSavedDeck(learnerId, deckId)) {
            return getSavedDeckDetail(learnerId, deckId);
        }
        Deck deck = deckStore.findPublishedDeckById(deckId).or(() -> deckStore.findById(deckId))
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        var access = new DeckAccessPolicy.Access(actor, clock.instant(),
                (deck.getStatus() == DeckStatus.ARCHIVED || deck.getStatus() == DeckStatus.REMOVED)
                        && deckStore.hasProgress(learnerId, deckId));
        accessPolicy.check(access, deck, Action.READ);
        boolean moderation = actor.hasRole("ADMIN")
                && (deck.getOwnerId() == null || deck.getVisibility() == DeckVisibility.PUBLIC);
        if (deck.getStatus() == DeckStatus.REMOVED && !moderation) {
            return removedDeckDetail(learnerId, deck);
        }
        boolean canManage = learnerId.equals(deck.getOwnerId())
                || (actor.hasRole("ADMIN") && deck.getOwnerId() == null);
        boolean canIncludeDeleted = includeDeleted && canManage;
        List<Flashcard> cards = canIncludeDeleted
                ? flashcardStore.findAllByDeckIdOrderByPosition(deck.getDeckId())
                : flashcardStore.findByDeckIdOrderByPosition(deck.getDeckId());
        return buildDeckDetail(learnerId, deck, cards, false, canManage);
    }

    VocabularyViews.DeckSummaryView deckSummary(UUID learnerId, Deck deck) {
        return deckDetail(learnerId, deck).deck();
    }

    VocabularyViews.DeckDetailView deckDetail(UUID learnerId, Deck deck) {
        return buildDeckDetail(learnerId, deck, flashcardStore.findByDeckIdOrderByPosition(deck.getDeckId()), false,
                learnerId.equals(deck.getOwnerId()));
    }

    private VocabularyViews.DeckDetailView removedDeckDetail(UUID learnerId, Deck deck) {
        boolean owner = learnerId.equals(deck.getOwnerId());
        var summary = new VocabularyViews.DeckSummaryView(deck.getDeckId(), null,
                owner ? deck.getTitle() : "Deck removed", null, null, null, 0, 0, 0, 0, 0, 0, 0,
                deck.getDisplayOrder(), false, deck.getOwnerId() == null ? "SYSTEM" : "USER", owner,
                deck.getVisibility(), deck.getStatus(), deck.getVersion(), null, null, null,
                owner ? deck.getRemovedReasonCode() : null);
        return new VocabularyViews.DeckDetailView(summary, List.of());
    }

    private boolean isSavedDeck(UUID learnerId, UUID deckId) {
        return deckId != null && savedCardStore.findDeckId(learnerId).filter(deckId::equals).isPresent();
    }

    private Deck savedDeck(UUID deckId) {
        return new Deck(deckId, SAVED_DECK_SLUG, "T\u1EEB \u0111\u00E3 l\u01B0u", "",
                "saved", "", false, Integer.MAX_VALUE, Instant.EPOCH);
    }

    private VocabularyViews.DeckDetailView getSavedDeckDetail(UUID learnerId, UUID deckId) {
        return buildDeckDetail(learnerId, savedDeck(deckId), flashcardStore.findPublishedSavedCards(learnerId), true, false);
    }

    private VocabularyViews.DeckDetailView buildDeckDetail(UUID learnerId, Deck deck, List<Flashcard> flashcards,
                                                           boolean systemGenerated, boolean canEdit) {
        Instant now = Instant.now(clock);
        List<UUID> cardIds = flashcards.stream().map(Flashcard::getCardId).toList();
        Map<UUID, LearnerCardProgress> progressMap = progressStore.findByLearnerIdAndCardIds(learnerId, cardIds);

        int totalCards = 0;
        int learningCards = 0;
        int reviewCards = 0;
        int longTermCards = 0;
        int dueCards = 0;

        List<VocabularyViews.FlashcardDetailView> cardViews = new ArrayList<>(flashcards.size());
        for (Flashcard f : flashcards) {
            boolean active = f.getDeletedAt() == null;
            if (active) {
                totalCards++;
            }
            LearnerCardProgress p = progressMap.get(f.getCardId());
            CardLearningState state = (p != null) ? p.getState() : CardLearningState.NEW;
            int intervalDays = (p != null) ? p.getIntervalDays() : 0;
            int repetitions = (p != null) ? p.getRepetitions() : 0;
            BigDecimal easeFactor = (p != null) ? p.getEaseFactor() : SpacedRepetitionEngine.INITIAL_EASE;
            Instant dueAt = (p != null) ? p.getDueAt() : null;
            boolean isDueNow = (p != null) && !p.getDueAt().isAfter(now);
            Long version = (p != null) ? p.getVersion() : 0L;

            if (active && p != null) {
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
                    version,
                    canEdit ? f.getContentVersion() : null,
                    f.getDeletedAt()
            ));
        }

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
                deck.getDisplayOrder(),
                systemGenerated,
                systemGenerated || deck.getOwnerId() != null ? "USER" : "SYSTEM",
                systemGenerated || learnerId.equals(deck.getOwnerId()),
                deck.getVisibility(),
                deck.getStatus(),
                deck.getVersion(),
                deck.getLicense(),
                deck.getAuthorAttribution(),
                deck.getCopiedFromDeckId(),
                deck.getStatus() == DeckStatus.REMOVED && learnerId.equals(deck.getOwnerId())
                        ? deck.getRemovedReasonCode() : null
        );

        return new VocabularyViews.DeckDetailView(summary, cardViews);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VocabularyViews.StudyQueueView getStudyQueue(boolean includeSaved, UUID learnerId, UUID deckId, int limit) {
        if (includeSaved && isSavedDeck(learnerId, deckId)) {
            return getSavedQueue(learnerId, deckId, limit);
        }
        if (deckId != null) {
            Deck deck = deckStore.findById(deckId)
                    .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
            checkStudyAccess(learnerId, deck);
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
                Deck d = deckCache.computeIfAbsent(card.getDeckId(), id -> deckStore.findById(id).orElse(null));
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
                Deck d = deckCache.computeIfAbsent(card.getDeckId(), id -> deckStore.findById(id).orElse(null));
                if (d != null) {
                    queueItems.add(new StudyQueueItem(card, d, null));
                }
            }
        }

        return buildStudyQueue(now, totalDueCount, totalNewCount, queueItems);
    }

    private void checkStudyAccess(UUID learnerId, Deck deck) {
        boolean hasProgress = deck.getStatus() == DeckStatus.ARCHIVED
                && deckStore.hasProgress(learnerId, deck.getDeckId());
        accessPolicy.check(new DeckAccessPolicy.Access(learnerId, false, false,
                clock.instant(), hasProgress), deck, Action.STUDY);
    }

    private VocabularyViews.StudyQueueView getSavedQueue(UUID learnerId, UUID deckId, int limit) {
        Instant now = Instant.now(clock);
        Deck deck = savedDeck(deckId);
        List<Flashcard> cards = flashcardStore.findPublishedSavedCards(learnerId);
        var progress = progressStore.findByLearnerIdAndCardIds(learnerId,
                cards.stream().map(Flashcard::getCardId).toList());
        List<StudyQueueItem> due = new ArrayList<>();
        List<StudyQueueItem> fresh = new ArrayList<>();
        for (Flashcard card : cards) {
            LearnerCardProgress current = progress.get(card.getCardId());
            if (current == null) {
                fresh.add(new StudyQueueItem(card, deck, null));
            } else if (!current.getDueAt().isAfter(now)) {
                due.add(new StudyQueueItem(card, deck, current));
            }
        }
        due.sort(Comparator.comparing(item -> item.progress().getDueAt()));
        var items = java.util.stream.Stream.concat(due.stream(), fresh.stream()).limit(limit).toList();
        return buildStudyQueue(now, due.size(), fresh.size(), items);
    }

    private VocabularyViews.StudyQueueView buildStudyQueue(Instant now, int totalDueCount, int totalNewCount,
                                                           List<StudyQueueItem> queueItems) {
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
                    p != null ? p.getDueAt() : null,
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

        Flashcard flashcard = flashcardStore.findById(request.cardId())
                .orElseThrow(() -> new CardNotFoundException("Card not found: " + request.cardId()));
        if (flashcard.getDeletedAt() != null) {
            throw deckUnavailable();
        }
        Deck studyDeck = deckStore.lockForStudy(learnerId, request.cardId()).orElseThrow(VocabularyApplicationService::deckUnavailable);
        try {
            checkStudyAccess(learnerId, studyDeck);
        } catch (DeckNotFoundException ex) {
            throw deckUnavailable();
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
    public VocabularyViews.LearnerVocabularyProgressView getLearnerProgress(boolean includeSaved, UUID learnerId) {
        Instant now = Instant.now(clock);
        Instant startOfDayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endOfDayUtc = startOfDayUtc.plus(1, ChronoUnit.DAYS);

        int totalCards = flashcardStore.countTotalPublished();
        List<VocabularyViews.DeckSummaryView> deckSummaries = getDeckSummaries(includeSaved, learnerId, null);

        int totalNewCards = 0;
        int totalLearningCards = 0;
        int totalReviewCards = 0;
        int totalDueNowCards = 0;
        int totalLongTermCards = 0;

        List<VocabularyViews.DeckProgressSummaryView> deckProgressList = new ArrayList<>(deckSummaries.size());
        for (VocabularyViews.DeckSummaryView s : deckSummaries) {
            if (!s.isSystemGenerated()) {
                totalNewCards += s.newCards();
                totalLearningCards += s.learningCards();
                totalReviewCards += s.reviewCards();
                totalDueNowCards += s.dueCards();
                totalLongTermCards += s.longTermCards();
            }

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
    public VocabularyViews.ReviewHistoryPageView getReviewHistory(boolean includeSaved, UUID learnerId, UUID deckId, int page, int size) {
        if (deckId != null && !(includeSaved && isSavedDeck(learnerId, deckId)) && !deckStore.isPublishedDeck(deckId)
                && reviewLogStore.countHistory(learnerId, deckId) == 0) {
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
                    flashcardStore.findPublishedById(id).map(Flashcard::getEnglishWord).orElse(null));
            String deckTitle = deckTitleCache.computeIfAbsent(log.getDeckId(), id ->
                    deckStore.findPublishedDeckById(id).map(Deck::getTitle).orElse(null));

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

    private static DeckOperationException deckUnavailable() {
        return new DeckOperationException(409, "DECK_UNAVAILABLE", "Card is unavailable for study");
    }

    private String humanIntervalLabel(int intervalDays, long durationSeconds) {
        if (intervalDays == 0 || durationSeconds == 600L) {
            return "10 phút";
        }
        return intervalDays + " ngày";
    }

    private record StudyQueueItem(Flashcard card, Deck deck, LearnerCardProgress progress) {}
}
