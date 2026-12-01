import { useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/components/atoms/Dialog';
import { formatTimeMs } from '@/features/listening/format';
import type { ExerciseDraft } from '@/types/listeningExercises';
import { exerciseChoices } from './exerciseDraft';

export function ExercisePreview({ questions, disabled }: { questions: ExerciseDraft[]; disabled: boolean }) {
  const [showAnswers, setShowAnswers] = useState(false);

  return (
    <Dialog onOpenChange={() => setShowAnswers(false)}>
      <DialogTrigger asChild>
        <Button type="button" variant="outline" disabled={disabled}>Xem trước bài tập</Button>
      </DialogTrigger>
      <DialogContent className="max-h-[85dvh] w-[calc(100%_-_1rem)] max-w-2xl overflow-y-auto">
        <DialogHeader>
          <DialogTitle>Xem trước bài tập</DialogTitle>
          <DialogDescription>{showAnswers ? 'Chế độ xem đáp án của chủ bài' : 'Chế độ người học'}</DialogDescription>
        </DialogHeader>
        <div>
          <Button type="button" variant="outline" size="sm" aria-pressed={showAnswers}
            onClick={() => setShowAnswers(!showAnswers)}>Hiện đáp án</Button>
        </div>
        {questions.map((question, index) => (
          <fieldset key={index} className="min-w-0 space-y-2 rounded-md border border-border p-3">
            <legend className="px-1 text-sm font-bold">Câu {index + 1}</legend>
            <p className="whitespace-pre-wrap break-words">{question.prompt.trim()}</p>
            {question.startMs !== '' && question.endMs !== ''
              && Number.isFinite(Number(question.startMs)) && Number.isFinite(Number(question.endMs)) && (
              <p className="text-sm text-ink-muted">
                {formatTimeMs(Number(question.startMs))} – {formatTimeMs(Number(question.endMs))}
              </p>
            )}
            {exerciseChoices.filter((choice) => choice !== 'D' || question.options.D.trim()).map((choice) => (
              <label key={choice} className="flex items-start gap-2 text-sm">
                <input type="radio" name={`exercise-preview-${index}`} value={choice} className="mt-1" />
                <span className="min-w-0 break-words">{choice}. {question.options[choice].trim()}</span>
              </label>
            ))}
            {showAnswers && <div className="space-y-1 text-sm">
              <p>Đáp án đúng: {question.correctChoice || 'Chưa chọn'}</p>
              {question.explanation.trim() && <p className="whitespace-pre-wrap break-words">{question.explanation.trim()}</p>}
            </div>}
          </fieldset>
        ))}
      </DialogContent>
    </Dialog>
  );
}
