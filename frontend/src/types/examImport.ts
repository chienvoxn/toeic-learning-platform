export type ImportState =
  | 'UPLOADING' | 'UPLOADED' | 'VALIDATING' | 'VALIDATED'
  | 'REJECTED' | 'DUPLICATE' | 'FAILED' | 'EXPIRED'
  | 'COMMITTING' | 'COMMITTED' | 'FAILED_COMMIT' | 'CANCELLED';

export interface ImportJob {
  importId: string;
  kind: 'EXAM';
  state: ImportState;
  createdAt: string;
  expiresAt: string;
  duplicate?: true;
  packageSha256Prefix?: string;
  summary: {
    countsByPart: PartCounts;
    warnings: number;
    errors: number;
  };
}

type PartCounts = Record<'5' | '6' | '7', number>;

export interface ImportJobDetail extends ImportJob {
  report?: ValidationReport;
  resultRefs?: ResultRef[];
}

export type ImportItemCode =
  | 'ITEM_DUPLICATE_ID' | 'ITEM_DUPLICATE_CONTENT' | 'ITEM_ANSWER_INVALID'
  | 'ITEM_OPTIONS_INVALID' | 'ITEM_GROUP_INCONSISTENT' | 'ITEM_PASSAGE_MISSING'
  | 'ITEM_MEDIA_MISSING' | 'ITEM_MEDIA_INVALID' | 'ITEM_EXPLANATION_MISSING'
  | 'ITEM_THIRD_PARTY' | 'ITEM_LICENSE_UNKNOWN' | 'FIELD_UNSUPPORTED'
  | 'SOURCE_NOT_APPROVED' | 'SOURCE_MISMATCH';

export interface ValidationReport {
  schemaVersion: number;
  source: { sourceId: string; name?: string; revision: string; approved: boolean };
  counts: {
    quizzes: number;
    questions: number;
    groups: number;
    warnings: number;
    errors: number;
    missingExplanation: number;
    byPart: PartCounts;
  };
  items: { sourceItemId?: string; severity: 'ERROR' | 'WARN'; code: string; field?: string }[];
  quarantined: { sourceItemId: string; reason: string }[];
  truncated: boolean;
}

export interface CommitResult {
  importId: string;
  state: 'COMMITTED';
  resultRefs: ResultRef[];
}

export interface ResultRef {
  position: number;
  kind: 'QUIZ' | 'LESSON';
  id: string;
  title: string;
  status: string;
  outputState: 'ACTIVE' | 'DELETED';
}

type OptionKey = 'A' | 'B' | 'C' | 'D';

export interface OwnerPreview {
  importId: string;
  quizKey: string;
  page: number;
  pageSize: number;
  totalPages: number;
  totalQuestions: number;
  quizzes: { quizKey: string; title: string; part: 5 | 6 | 7; premium: boolean; questionCount: number }[];
  questions: {
    sourceItemId: string;
    position: number;
    groupKey: string | null;
    prompt: string;
    options: { key: OptionKey; text: string }[];
    correct: OptionKey;
    explanation: { vi: string | null; en: string | null };
    passage: { ref: string; text: string } | null;
  }[];
}

export type ImportErrorCode =
  | 'IMPORT_NOT_A_PACKAGE' | 'IMPORT_ARCHIVE_UNSAFE' | 'IMPORT_PACKAGE_TOO_LARGE'
  | 'IMPORT_ACTIVE_LIMIT' | 'IMPORT_BUSY' | 'IMPORT_ALREADY_COMMITTED'
  | 'IMPORT_IN_PROGRESS' | 'IMPORT_STATE_INVALID' | 'IMPORT_EXPIRED'
  | 'IMPORT_DISABLED' | 'IMPORT_NOT_FOUND' | 'INVALID_PARAMETER'
  | 'DEPENDENCY_UNAVAILABLE' | 'INSUFFICIENT_STORAGE';
