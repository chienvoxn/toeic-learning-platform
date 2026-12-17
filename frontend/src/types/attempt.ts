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
  quizId: string;
  status: 'IN_PROGRESS' | 'GRADED';
  total: number;
  correct: number | null;
  createdAt: string;
  questions: AttemptQuestion[];
}

export interface AnswerPayload {
  choice: 'A' | 'B' | 'C' | 'D';
}
