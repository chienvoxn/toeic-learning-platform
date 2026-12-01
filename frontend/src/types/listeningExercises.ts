export type ExerciseChoice = 'A' | 'B' | 'C' | 'D';

export type ExerciseOptions = Record<Exclude<ExerciseChoice, 'D'>, string> & { D?: string };

export interface ExerciseQuestion {
  questionId: string;
  position: number;
  prompt: string;
  options: ExerciseOptions;
  correctChoice: ExerciseChoice;
  explanation: string | null;
  startMs: number | null;
  endMs: number | null;
}

export interface ExerciseSet {
  version: number;
  questions: ExerciseQuestion[];
}

export interface ExerciseQuestionInput extends Pick<ExerciseQuestion, 'position' | 'prompt' | 'options' | 'correctChoice'> {
  explanation?: string;
  startMs?: number;
  endMs?: number;
}

export interface PutExercisesRequest {
  version: number;
  questions: ExerciseQuestionInput[];
}

export interface ExerciseDraft {
  prompt: string;
  options: Record<ExerciseChoice, string>;
  correctChoice: ExerciseChoice | '';
  explanation: string;
  startMs: string;
  endMs: string;
}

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

export interface ExerciseStartResult {
  attempt: ExerciseInProgressAttempt;
  created: boolean;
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

export type ExerciseAttemptDetail = ExerciseInProgressAttempt | ExerciseSubmittedAttempt;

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

export interface ExerciseHistoryItem {
  attemptId: string;
  lessonId: string;
  lessonTitle: string;
  correctCount: number;
  totalQuestions: number;
  scorePercent: number;
  submittedAt: string;
}

export interface ExerciseHistoryPage {
  items: ExerciseHistoryItem[];
  total: number;
  page: number;
  size: number;
}

export interface ExerciseStatsScope {
  retainedAttemptsOnly: boolean;
  maxSubmittedPerLesson: number;
}

export interface ExerciseTrendPoint {
  attemptId: string;
  lessonId: string;
  lessonTitle: string;
  scorePercent: number;
  submittedAt: string;
}

export interface ExerciseLessonBest {
  lessonId: string;
  lessonTitle: string;
  bestScorePercent: number;
  retainedAttempts: number;
}

export interface ExerciseTopicStats {
  topic: string;
  attemptCount: number;
  averageScorePercent: number | null;
}

export interface ExerciseLevelStats {
  level: string;
  attemptCount: number;
  averageScorePercent: number | null;
}

export interface ExerciseStatistics {
  scope: ExerciseStatsScope;
  attemptCount: number;
  lessonsPracticed: number;
  averageScorePercent: number | null;
  trend: ExerciseTrendPoint[];
  bestByLesson: ExerciseLessonBest[];
  byTopic: ExerciseTopicStats[];
  byLevel: ExerciseLevelStats[];
}
