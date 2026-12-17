export interface AttemptQuestion {
  id: string;
  position: number;
  prompt: string;
  choices: Record<string, string>;
  selectedChoice: string | null;
  correct: boolean | null;       // Null when IN_PROGRESS, boolean when GRADED
  correctChoice?: string | null; // Null when IN_PROGRESS, stored answer key when GRADED
  explanation: string | null;   // Null when IN_PROGRESS, string when GRADED
  passageText?: string | null;
  audioUrl?: string | null;
  imageUrl?: string | null;
  mediaAccess?: 'PUBLIC' | 'AUTH' | null;
  groupId?: string | null;
  part?: number;
  examPosition?: number;
}

export interface ExamGroup {
  id: string;
  position: number;
  kind: string;
  documents: {
    id: string;
    position: number;
    kind: string;
    body: string | null;
    altText: string | null;
    mediaId: string | null;
    mediaContentType: string | null;
  }[];
  questionIds: string[];
}

export interface ExamProgress {
  currentPosition: number;
  elapsedSeconds: number;
  clientRevision: number;
}

export interface AttemptView {
  progress?: ExamProgress | null;
  resumable?: boolean;
  id: string;
  quizId: string | null;
  status: 'IN_PROGRESS' | 'GRADED';
  total: number;
  correct: number | null;
  createdAt: string;
  questions: AttemptQuestion[];
  testId?: string;
  testTitle?: string;
  revision?: number;
  mode?: 'FULL' | 'PART';
  parts?: number[];
  durationMinutes?: number;
  totalQuestions?: number;
  sections?: { part: number; firstPosition: number; lastPosition: number; groups: ExamGroup[] }[];
  finishReason?: 'MANUAL' | 'TIME_LIMIT';
  breakdown?: { part: number; total: number; correct: number; answered: number }[];
  listening?: { total: number; correct: number };
  reading?: { total: number; correct: number };
}

export interface AnswerPayload {
  choice: 'A' | 'B' | 'C' | 'D';
}
