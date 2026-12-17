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

export type DeckVisibility = 'PRIVATE' | 'PUBLIC';

export type DeckStatus = 'ACTIVE' | 'ARCHIVED' | 'DELETED' | 'REMOVED';

export type DeckCategory =
  | 'BUSINESS'
  | 'OFFICE'
  | 'TRAVEL'
  | 'SHOPPING'
  | 'FINANCE'
  | 'OTHER';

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
  ownerType?: string;
  isMine?: boolean;
  visibility?: DeckVisibility;
  status?: DeckStatus;
  version?: number;
  license?: string | null;
  authorAttribution?: string | null;
  sourceNote?: string | null;
  copiedFromDeckId?: string | null;
  removedReasonCode?: string | null;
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
  contentVersion?: number;
  deletedAt?: string | null;
}

export interface DeckMetadataRequest {
  title: string;
  description?: string;
  category: DeckCategory | string;
  cefrLevel: string;
}

export interface CardInputRequest {
  englishWord: string;
  ipa?: string;
  partOfSpeech?: string;
  vietnameseMeaning: string;
  exampleSentenceEn?: string;
  exampleSentenceVi?: string;
  toeicTip?: string;
}

export interface CopyDeckRequest {
  title?: string;
}

export interface DeckDetailView {
  deck: DeckSummaryView;
  cards: FlashcardDetailView[];
}

export interface LookupCardView {
  cardId: string;
  deckId: string;
  englishWord: string;
  ipa: string | null;
  partOfSpeech: string | null;
  vietnameseMeaning: string;
  exampleSentenceEn: string | null;
  exampleSentenceVi: string | null;
  toeicTip: string | null;
  saved: boolean;
}

export interface SaveCardRequest {
  cardId: string;
}

export interface SavedCardView {
  cardId: string;
  savedDeckId: string;
  saved: boolean;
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

export type LessonSourceType = 'UPLOAD' | 'YOUTUBE';
export type LessonLevel = 'BEGINNER' | 'INTERMEDIATE' | 'ADVANCED';

export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CatalogEntry {
  id: string;
  title: string;
  description: string | null;
  topic: string | null;
  level: LessonLevel | string | null;
  source: { type: LessonSourceType };
  publishedAt: string;
  hasTranscript: boolean;
  hasLinkedQuiz: boolean;
  hasExercises?: boolean;
}

export interface LessonSourceView {
  type: LessonSourceType;
  youtubeVideoId?: string | null;
  embed?: boolean | null;
  reason?: string | null;
}

export interface LessonDetail {
  id: string;
  status: string;
  title: string;
  description: string | null;
  topic: string | null;
  level: LessonLevel | string | null;
  source: LessonSourceView;
  transcript: {
    available: boolean;
    segmentCount: number;
  };
  exercises?: {
    available: boolean;
    questionCount: number;
  };
  publishedAt: string | null;
}

export interface TranscriptSegment {
  startMs: number;
  endMs: number;
  text: string;
}

export interface LessonTranscript {
  version: number;
  segments: TranscriptSegment[];
}

export interface PlaybackStream {
  url: string;
  credential: string;
  expiresAt: string;
  renewAfter: string;
}

export interface UploadPlaybackResponse {
  sourceType: 'UPLOAD';
  stream: PlaybackStream;
  cookieHeader?: string;
}

export type ExerciseChoice = 'A' | 'B' | 'C' | 'D';

export type ExerciseOptions = Record<Exclude<ExerciseChoice, 'D'>, string> & {
  D?: string;
};

export interface ExercisePromptQuestion {
  position: number;
  prompt: string;
  options: ExerciseOptions;
  startMs: number | null;
  endMs: number | null;
}

export interface ExerciseInProgressAttempt {
  attemptId: string;
  status: 'IN_PROGRESS';
  expiresAt: string;
  totalQuestions: number;
  questions: ExercisePromptQuestion[];
}

export interface ExerciseGradeItem {
  position: number;
  prompt: string;
  options: ExerciseOptions;
  startMs: number | null;
  endMs: number | null;
  chosen: ExerciseChoice | null;
  correctChoice: ExerciseChoice;
  isCorrect: boolean;
  explanation: string | null;
}

export interface ExerciseSubmittedAttempt {
  attemptId: string;
  status: 'SUBMITTED';
  lessonId: string;
  lessonTitle: string;
  startedAt: string;
  submittedAt: string;
  correctCount: number;
  totalQuestions: number;
  scorePercent: number;
  questions: ExerciseGradeItem[];
}

export interface ExerciseSubmitSelection {
  position: number;
  choice: ExerciseChoice | null;
}

export interface ExerciseSubmitRequest {
  answers: ExerciseSubmitSelection[];
}

export interface ExerciseAttemptSummary {
  attemptId: string;
  status: 'SUBMITTED';
  correctCount: number;
  totalQuestions: number;
  scorePercent: number;
  submittedAt: string;
}
