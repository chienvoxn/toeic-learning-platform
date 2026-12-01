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
