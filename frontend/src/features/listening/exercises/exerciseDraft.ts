import { toNestErrors } from '@hookform/resolvers';
import type { FieldError, Resolver } from 'react-hook-form';
import { z } from 'zod';
import type { ExerciseDraft, ExerciseQuestion, ExerciseQuestionInput } from '@/types/listeningExercises';

export const exerciseChoices = ['A', 'B', 'C', 'D'] as const;
export const maxExerciseQuestions = 30;
const maxExerciseTimeMs = 43_200_000;

export function emptyExerciseDraft(): ExerciseDraft {
  return { prompt: '', options: { A: '', B: '', C: '', D: '' }, correctChoice: '', explanation: '', startMs: '', endMs: '' };
}

export function toExerciseDrafts(questions: ExerciseQuestion[]): ExerciseDraft[] {
  return [...questions].sort((a, b) => a.position - b.position).map((question) => ({
    prompt: question.prompt,
    options: { ...question.options, D: question.options.D ?? '' },
    correctChoice: question.correctChoice,
    explanation: question.explanation ?? '',
    startMs: question.startMs?.toString() ?? '',
    endMs: question.endMs?.toString() ?? '',
  }));
}

function trimText(value: string) {
  // The Content service trims ASCII whitespace before counting Unicode code points.
  return value.replace(/^[ \n]+|[ \n]+$/g, '');
}

function textProblem(value: string, max: number, required: boolean, multiline: boolean) {
  for (const character of value) {
    const point = character.codePointAt(0) ?? 0;
    const control = point < 32 || (point >= 127 && point <= 159);
    if ((control && !(multiline && point === 10)) || (point >= 0xd800 && point <= 0xdfff)) {
      return 'Văn bản chứa ký tự điều khiển hoặc ký tự không hợp lệ.';
    }
  }
  const length = Array.from(trimText(value)).length;
  if (required && length === 0) return 'Vui lòng nhập nội dung.';
  if (length > max) return `Nội dung tối đa ${max} ký tự.`;
}

function caseInsensitive(value: string) {
  // Java compares code points without expanding characters such as ß into SS.
  return Array.from(value, (character) => {
    const upper = character.toUpperCase();
    if (upper === 'İ') return 'i';
    return Array.from(upper).length === 1 ? upper.toLowerCase() : character.toLowerCase();
  }).join('');
}

const questionSchema = z.object({
  prompt: z.string(),
  options: z.object({ A: z.string(), B: z.string(), C: z.string(), D: z.string() }),
  correctChoice: z.enum(['', ...exerciseChoices]),
  explanation: z.string(),
  startMs: z.string(),
  endMs: z.string(),
}).superRefine((question, context) => {
  function issue(path: string[], message: string | undefined) {
    if (message) context.addIssue({ code: 'custom', path, message });
  }

  issue(['prompt'], textProblem(question.prompt, 500, true, true));
  issue(['explanation'], textProblem(question.explanation, 1000, false, true));
  const options = exerciseChoices.map((choice) => caseInsensitive(trimText(question.options[choice])));
  exerciseChoices.forEach((choice, index) => {
    const problem = textProblem(question.options[choice], 200, choice !== 'D', false);
    const value = options[index];
    const duplicate = value && options.some((other, otherIndex) => index !== otherIndex && value === other);
    issue(['options', choice], problem ?? (duplicate ? 'Các lựa chọn phải khác nhau.' : undefined));
  });

  if (!question.correctChoice || !trimText(question.options[question.correctChoice])) {
    issue(['correctChoice'], 'Chọn đáp án đúng trong các lựa chọn có nội dung.');
  }

  const { startMs, endMs } = question;
  if (!startMs && !endMs) return;
  const validTime = (value: string) => /^\d+$/.test(value) && Number(value) <= maxExerciseTimeMs;
  const timeMessage = 'Nhập số nguyên từ 0 đến 43 200 000 ms.';
  issue(['startMs'], validTime(startMs) ? undefined : timeMessage);
  issue(['endMs'], validTime(endMs) ? undefined : timeMessage);
  if (validTime(startMs) && validTime(endMs) && Number(startMs) >= Number(endMs)) {
    issue(['endMs'], 'Thời điểm kết thúc phải sau thời điểm bắt đầu.');
  }
});

export const exerciseFormSchema = z.object({
  questions: z.array(questionSchema).max(maxExerciseQuestions, 'Bộ bài tập có tối đa 30 câu hỏi.'),
});

export type ExerciseFormValues = z.infer<typeof exerciseFormSchema>;

export const resolveExerciseForm: Resolver<ExerciseFormValues> = (values, _context, options) => {
  const result = exerciseFormSchema.safeParse(values);
  if (result.success) return { values: result.data, errors: {} };

  const errors: Record<string, FieldError> = {};
  for (const issue of result.error.issues) {
    errors[issue.path.join('.')] ??= { type: issue.code, message: issue.message };
  }
  return { values: {}, errors: toNestErrors(errors, options) };
};

export function toExerciseInputs(drafts: ExerciseDraft[]): ExerciseQuestionInput[] {
  return drafts.map(({ prompt, options, correctChoice, explanation, startMs, endMs }, index) => {
    if (!correctChoice) throw new Error('Missing validated exercise choice');
    const d = trimText(options.D);
    const explanationText = trimText(explanation);
    return {
      position: index + 1,
      prompt: trimText(prompt),
      options: { A: trimText(options.A), B: trimText(options.B), C: trimText(options.C), ...(d ? { D: d } : {}) },
      correctChoice,
      ...(explanationText ? { explanation: explanationText } : {}),
      ...(startMs && endMs ? { startMs: Number(startMs), endMs: Number(endMs) } : {}),
    };
  });
}
