export type CardLearningState = 'NEW' | 'LEARNING' | 'REVIEW' | 'RELEARNING';

export type ReviewRating = 'AGAIN' | 'HARD' | 'GOOD' | 'EASY';

export interface DeckSummaryView {
  deckId: string;
  slug: string;
  title: string;
  description: string;
  category: string;
  cefrLevel: string;
  totalCards: number;
  newCards: number;
  dueCards: number;
  dueNowCards: number;
  learningCards: number;
  reviewCards: number;
  longTermCards: number;
  displayOrder: number;
}

export interface FlashcardDetailView {
  cardId: string;
  position: number;
  englishWord: string;
  ipa: string;
  partOfSpeech: string;
  vietnameseMeaning: string;
  exampleSentenceEn: string;
  exampleSentenceVi: string;
  toeicTip: string | null;
  state: CardLearningState;
  intervalDays: number;
  repetitions: number;
  easeFactor: number;
  dueAt: string | null;
  isDueNow: boolean;
  version: number;
}

export interface DeckDetailView {
  deck: DeckSummaryView;
  cards: FlashcardDetailView[];
}

export interface IntervalPreviewView {
  humanLabel: string;
  intervalDurationSeconds: number;
}

export interface StudyCardView {
  cardId: string;
  deckId: string;
  deckTitle: string;
  category: string;
  position: number;
  englishWord: string;
  ipa: string;
  partOfSpeech: string;
  vietnameseMeaning: string;
  exampleSentenceEn: string;
  exampleSentenceVi: string;
  toeicTip: string | null;
  currentState: CardLearningState;
  intervalDays: number;
  repetitions: number;
  easeFactor: number;
  version: number;
  intervalPreviews: Record<ReviewRating, IntervalPreviewView>;
}

export interface StudyQueueView {
  generatedAt: string;
  dueCountTotal: number;
  newCountTotal: number;
  cards: StudyCardView[];
}

export interface SubmitReviewRequest {
  requestId: string;
  cardId: string;
  rating: ReviewRating;
  expectedVersion: number;
}

export interface SubmitReviewResponse {
  reviewId: string;
  requestId: string;
  cardId: string;
  rating: ReviewRating;
  previousState: CardLearningState;
  newState: CardLearningState;
  intervalDays: number;
  intervalDurationSeconds: number;
  humanIntervalLabel: string;
  easeFactor: number;
  repetitions: number;
  dueAt: string;
  reviewedAt: string;
  version: number;
  idempotentReplay: boolean;
}

export interface DeckProgressSummaryView {
  deckId: string;
  slug: string;
  title: string;
  category: string;
  totalCards: number;
  newCards: number;
  learningCards: number;
  reviewCards: number;
  dueCards: number;
  dueNowCards: number;
  longTermCards: number;
}

export interface LearnerVocabularyProgressView {
  asOfUtc: string;
  totalCards: number;
  newCards: number;
  learningCards: number;
  reviewCards: number;
  dueCards: number;
  dueNowCards: number;
  longTermCards: number;
  reviewedTodayCards: number;
  totalReviews: number;
  recallRatingRatePercent: number | null;
  decks: DeckProgressSummaryView[];
}

export interface ReviewHistoryItemView {
  reviewId: string;
  cardId: string;
  deckId: string;
  deckTitle: string;
  englishWord: string;
  rating: ReviewRating;
  previousState: CardLearningState;
  newState: CardLearningState;
  previousIntervalDays: number;
  newIntervalDays: number;
  intervalDurationSeconds: number;
  dueAt: string;
  reviewedAt: string;
  version: number;
}

export interface ReviewHistoryPageView {
  items: ReviewHistoryItemView[];
  total: number;
  page: number;
  size: number;
}

export interface VocabularyErrorResponse {
  code: string;
  message: string;
  details?: unknown;
}
