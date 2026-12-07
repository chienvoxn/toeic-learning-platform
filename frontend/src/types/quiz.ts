export interface QuizView {
  id: string;
  title: string;
  part: number;
  premium: boolean;
  count: number;
}

export interface PublicQuestion {
  id: string;
  prompt: string;
  choices: Record<string, string>;
  passageText?: string | null;
  audioUrl?: string | null;
  imageUrl?: string | null;
  mediaAccess?: 'PUBLIC' | 'AUTH' | null;
  groupId?: string | null;
}

export type QuizAccess = 'FULL' | 'METADATA_ONLY';
export type QuizAccessReason = 'LOGIN_REQUIRED' | 'PREMIUM_REQUIRED' | null;

export interface QuizDetail {
  quiz: QuizView;
  access?: QuizAccess;
  accessReason?: QuizAccessReason;
  questions: PublicQuestion[];
}

export interface QuestionInput {
  prompt: string;
  a: string;
  b: string;
  c: string;
  d?: string | null;
  answer: string;
  explanation: string;
  passageText?: string | null;
  audioUrl?: string | null;
  imageUrl?: string | null;
  groupId?: string | null;
}

export interface QuizInput {
  title: string;
  part: number;
  premium: boolean;
  questions: QuestionInput[];
}

export type ProvenanceStatus = 'NONE' | 'REVIEW_REQUIRED' | 'REVIEWED';

export type QuizConflictCode =
  | 'VERSION_CONFLICT'
  | 'QUIZ_ALREADY_PUBLISHED'
  | 'PROVENANCE_REVIEW_REQUIRED'
  | 'PROVENANCE_NOT_APPLICABLE'
  | 'PROVENANCE_SOURCE_UNAVAILABLE';

export interface ProvenanceSourceMetadata {
  name: string | null;
  url: string | null;
  retrievedAt: string | null;
  attributionText: string | null;
}

export interface ProvenanceSourceView {
  sourceId: string;
  revision: string;
  kind: string;
  licenseSpdx: string;
  licenseTextSha256: string;
  attributionRequired: boolean | null;
  approvedAt: string;
  metadata?: ProvenanceSourceMetadata | null;
}

export interface ProvenanceView {
  reviewRequired: boolean;
  reviewedAt: string | null;
  recordVersion: string;
  source: ProvenanceSourceView | null;
}

export interface ProvenanceReviewResponse {
  quizId: string;
  reviewed: boolean;
  reviewedAt: string;
  alreadyReviewed: boolean;
}

export interface OwnedQuiz {
  id: string;
  title: string;
  part: number;
  premium: boolean;
  count: number;
  status: 'PUBLISHED' | 'DRAFT';
  version: number;
  provenance?: ProvenanceView | null;
}

export interface DraftDetail {
  quiz: OwnedQuiz;
  questions: QuestionInput[];
}

export interface AdminQuiz extends OwnedQuiz {
  ownerUserId: string;
  provenanceStatus?: ProvenanceStatus;
}

export interface AdminQuizzes {
  quizzes: AdminQuiz[];
  total: number;
  page: number;
  size: number;
}

export interface MediaUploadResponse {
  url: string;
  mediaType: string;
  size: number;
}
