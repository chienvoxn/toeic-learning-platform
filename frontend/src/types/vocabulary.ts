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
  isSystemGenerated?: boolean;
  ownerType?: string;
  isMine?: boolean;
  visibility?: DeckVisibility;
  status?: DeckStatus;
  version?: number;
  license?: DeckLicense | string | null;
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
  toeicTip: string | null;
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

export type DeckStatus = 'ACTIVE' | 'ARCHIVED' | 'DELETED' | 'REMOVED';
export type DeckVisibility = 'PRIVATE' | 'PUBLIC';
export type DeckLicense =
  | 'OWNER_CREATED'
  | 'CC0'
  | 'CC_BY'
  | 'CC_BY_SA'
  | 'OTHER_DECLARED';

export const VOCABULARY_CATEGORIES = [
  'BUSINESS',
  'OFFICE',
  'TRAVEL',
  'SHOPPING',
  'FINANCE',
  'OTHER',
] as const;

export type VocabularyCategory = (typeof VOCABULARY_CATEGORIES)[number];

export const VOCABULARY_CATEGORY_LABELS: Record<VocabularyCategory, string> = {
  BUSINESS: 'Kinh doanh (BUSINESS)',
  OFFICE: 'Văn phòng (OFFICE)',
  TRAVEL: 'Du lịch (TRAVEL)',
  SHOPPING: 'Mua sắm (SHOPPING)',
  FINANCE: 'Tài chính (FINANCE)',
  OTHER: 'Khác (OTHER)',
};

export const VOCABULARY_CEFR_LEVELS = [
  'A1',
  'A2',
  'B1',
  'B2',
  'C1',
  'C2',
] as const;

export const VOCABULARY_FIELD_LIMITS = {
  deckTitle: 160,
  deckDescription: 500,
  cefrLevel: 10,
  authorAttribution: 300,
  sourceNote: 500,
  englishWord: 120,
  ipa: 120,
  partOfSpeech: 32,
  vietnameseMeaning: 300,
  exampleSentenceEn: 500,
  exampleSentenceVi: 500,
  toeicTip: 400,
} as const;

export interface DeckMetadataRequest {
  title: string;
  description: string;
  category: string;
  cefrLevel: string;
  license?: string | null;
  authorAttribution?: string | null;
  sourceNote?: string | null;
}

export interface PublishDeckRequest {
  license: DeckLicense;
  authorAttribution: string;
  sourceNote?: string;
  rightsConfirmed: boolean;
}

export interface CardInputRequest {
  englishWord: string;
  ipa: string;
  partOfSpeech: string;
  vietnameseMeaning: string;
  exampleSentenceEn: string;
  exampleSentenceVi: string;
  toeicTip?: string | null;
  position?: number;
}

export interface ReorderCardsRequest {
  orderedCardIds: string[];
}

export type AdminModerationScope = 'PUBLIC' | 'SYSTEM';

export type AdminRemovalReasonCode =
  | 'COPYRIGHT'
  | 'INAPPROPRIATE'
  | 'SPAM'
  | 'INACCURATE'
  | 'OTHER';

export type AdminRestoreAs = 'PUBLIC' | 'PRIVATE';

export interface AdminOwnerSummary {
  ownerId: string;
  ownerDisplayName: string | null;
}

export interface AdminDeckSummaryView {
  deckId: string;
  slug: string;
  title: string;
  description: string | null;
  category: string;
  cefrLevel: string;
  ownerType: string;
  owner: AdminOwnerSummary | null;
  visibility: DeckVisibility | string;
  status: DeckStatus | string;
  version: number;
  cardCount: number;
  license: string | null;
  authorAttribution: string | null;
  removedAt: string | null;
  removedReasonCode: string | null;
  removedNote: string | null;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface AdminDeckPageView {
  items: AdminDeckSummaryView[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface AdminRemoveDeckRequest {
  reasonCode: AdminRemovalReasonCode;
  note: string;
}

export interface AdminRestoreDeckRequest {
  restoreAs: AdminRestoreAs;
  note?: string;
}

export interface DeckAuditEntryView {
  auditId: number;
  deckId: string;
  actorId: string | null;
  actorRole: string | null;
  action: string;
  fromStatus: string | null;
  fromVisibility: string | null;
  toStatus: string | null;
  toVisibility: string | null;
  reasonCode: string | null;
  note: string | null;
  at: string;
}

export interface AdminUserUsageView {
  userId: string;
  activeDecks: number;
  totalCards: number;
}
