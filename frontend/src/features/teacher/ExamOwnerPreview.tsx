import { useEffect, useRef } from 'react';
import { Button } from '@/components/atoms/Button';
import type { OwnerPreview } from '@/types/examImport';

interface Props {
  preview: OwnerPreview;
  busy: boolean;
  onSelect: (selection: { quizKey: string; page: number }) => void;
  onClose: () => void;
}

export function ExamOwnerPreview({ preview, busy, onSelect, onClose }: Props) {
  const heading = useRef<HTMLHeadingElement>(null);
  const { quizzes, quizKey, page, totalPages, totalQuestions, questions } = preview;
  const currentQuiz = quizzes.find(quiz => quiz.quizKey === quizKey);
  useEffect(() => { heading.current?.focus(); }, [quizKey, page]);

  return (
    <section aria-labelledby="exam-preview-title" aria-busy={busy} className="space-y-4 border-t pt-4">
      <h2 id="exam-preview-title" ref={heading} tabIndex={-1} className="text-lg font-semibold">Xem trước dành cho chủ gói</h2>
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor="exam-preview-quiz">Đề xem trước</label>
        <select id="exam-preview-quiz" className="rounded border bg-background p-2" disabled={busy} value={quizKey}
          onChange={event => onSelect({ quizKey: event.currentTarget.value, page: 1 })}>
          {quizzes.map(quiz => <option key={quiz.quizKey} value={quiz.quizKey}>Part {quiz.part} · {quiz.title}</option>)}
        </select>
        <Button variant="outline" onClick={onClose}>Đóng xem trước</Button>
      </div>
      {currentQuiz && <h3 className="font-semibold">Part {currentQuiz.part} · {currentQuiz.title}</h3>}
      <p>Trang {page}/{totalPages} · {totalQuestions} câu hỏi</p>
      <ol className="space-y-4">
        {questions.map((question, index) => {
          const previous = questions[index - 1];
          const startsGroup = index === 0 || previous?.groupKey !== question.groupKey;
          return (
            <li key={question.sourceItemId} className="space-y-2 rounded border p-3">
              {startsGroup && question.groupKey && <h4 className="font-semibold">Nhóm {question.groupKey}</h4>}
              {question.passage && (startsGroup || previous?.passage?.ref !== question.passage.ref) && (
                <p className="whitespace-pre-wrap">{question.passage.text}</p>
              )}
              <p className="whitespace-pre-wrap font-semibold">Câu {question.position}. {question.prompt}</p>
              <ul>
                {question.options.map(option => <li key={option.key}>{option.key}. {option.text}</li>)}
              </ul>
              <p>Đáp án đúng: {question.correct}</p>
              {question.explanation.vi && <p className="whitespace-pre-wrap">{question.explanation.vi}</p>}
              {question.explanation.en && <p className="whitespace-pre-wrap" lang="en">{question.explanation.en}</p>}
            </li>
          );
        })}
      </ol>
      <div className="flex gap-2">
        <Button variant="outline" disabled={busy || page <= 1} onClick={() => onSelect({ quizKey, page: page - 1 })}>Trang trước</Button>
        <Button variant="outline" disabled={busy || page >= totalPages} onClick={() => onSelect({ quizKey, page: page + 1 })}>Trang sau</Button>
      </div>
    </section>
  );
}
