export interface LoginRequest {
  email: string;
  password: string;
}

export interface LoginResponse {
  accessToken: string;
  tokenType?: string;
  user?: {
    id: string;
    email: string;
    fullName?: string;
    role?: string;
  };
}

export interface GameBadgeDto {
  code: string;
  awardedAt: string;
}

/**
 * Contract: G0 §2.6 GET /api/v1/interactions/game/me
 */
export interface GameMeResponse {
  totalXp: number;
  level: number;
  xpIntoLevel: number;
  xpForNextLevel: number;
  currentStreak: number;
  longestStreak: number;
  todayXp: number;
  dailyGoalXp: number;
  goalCompletedToday: boolean;
  badges: GameBadgeDto[];
}

export interface ApiErrorPayload {
  code: string;
  message: string;
  details?: unknown;
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details?: unknown;

  constructor(status: number, payload: ApiErrorPayload) {
    super(payload.message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = payload.code;
    this.details = payload.details;
  }
}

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
  toeicTip: string;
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
  toeicTip: string;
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
