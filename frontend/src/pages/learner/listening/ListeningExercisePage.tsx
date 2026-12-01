import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { startExerciseAttempt, submitExerciseAttempt } from '@/api/listeningExercises';
import { AttemptErrorAlert } from '@/features/listening/exercises/AttemptErrorAlert';
import { AttemptQuestionCard } from '@/features/listening/exercises/AttemptQuestionCard';
import type {
  ExerciseAttemptSummary,
  ExerciseChoice,
  ExerciseInProgressAttempt,
  ExercisePromptQuestion,
} from '@/types/listeningExercises';

function sanitizeInProgress(attempt: ExerciseInProgressAttempt): ExerciseInProgressAttempt {
  return {
    attemptId: attempt.attemptId,
    status: attempt.status,
    expiresAt: attempt.expiresAt,
    totalQuestions: attempt.totalQuestions,
    questions: attempt.questions.map(
      (q): ExercisePromptQuestion => ({
        position: q.position,
        prompt: q.prompt,
        options: q.options,
        startMs: q.startMs,
        endMs: q.endMs,
      }),
    ),
  };
}

export function ListeningExercisePage() {
  const { lessonId } = useParams<{ lessonId: string }>();

  const [attempt, setAttempt] = useState<ExerciseInProgressAttempt | null>(null);
  const [isResumed, setIsResumed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [startError, setStartError] = useState<unknown>(null);

  const [answers, setAnswers] = useState<Record<number, ExerciseChoice | null>>({});
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<unknown>(null);
  const [summary, setSummary] = useState<ExerciseAttemptSummary | null>(null);

  const beginAttempt = useCallback(async () => {
    if (!lessonId) return;
    setLoading(true);
    setStartError(null);
    setSubmitError(null);
    setSummary(null);
    try {
      const result = await startExerciseAttempt(lessonId);
      setAttempt(sanitizeInProgress(result.attempt));
      setIsResumed(!result.created);
      setAnswers({});
    } catch (err) {
      setAttempt(null);
      setStartError(err);
    } finally {
      setLoading(false);
    }
  }, [lessonId]);

  useEffect(() => {
    void beginAttempt();
  }, [beginAttempt]);

  const handleSelect = (position: number, choice: ExerciseChoice | null) => {
    setAnswers((prev) => ({ ...prev, [position]: choice }));
  };

  const handleSubmit = async () => {
    if (!attempt || submitting) return;
    setSubmitting(true);
    setSubmitError(null);
    try {
      const payload = {
        answers: attempt.questions.map((q) => ({
          position: q.position,
          choice: answers[q.position] ?? null,
        })),
      };
      const result = await submitExerciseAttempt(attempt.attemptId, payload);
      setSummary(result);
    } catch (err) {
      setSubmitError(err);
    } finally {
      setSubmitting(false);
    }
  };

  if (!lessonId) {
    return (
      <div className="mx-auto max-w-3xl p-6">
        <p role="alert" className="text-sm font-semibold text-red-700">
          Thiếu mã bài nghe.
        </p>
      </div>
    );
  }

  if (loading) {
    return (
      <div className="mx-auto max-w-3xl space-y-4 p-6" aria-busy="true">
        <div className="h-8 w-64 animate-pulse rounded bg-slate-200" />
        <div className="h-32 animate-pulse rounded-lg bg-slate-200" />
      </div>
    );
  }

  if (startError) {
    return (
      <div className="mx-auto max-w-3xl space-y-4 p-6">
        <AttemptErrorAlert error={startError} onRetry={() => void beginAttempt()} />
        <Link
          to={`/listening/${encodeURIComponent(lessonId)}`}
          className="inline-block text-sm font-semibold underline"
        >
          Quay lại bài nghe
        </Link>
      </div>
    );
  }

  if (summary) {
    return (
      <div className="mx-auto max-w-3xl space-y-6 p-6">
        <div className="rounded-lg border-2 border-border bg-card p-6 shadow-brutal-sm">
          <h1 className="text-2xl font-extrabold text-ink">Đã nộp bài tập</h1>
          <dl className="mt-4 grid grid-cols-1 gap-3 text-sm sm:grid-cols-2">
            <div>
              <dt className="text-ink-muted">Mã lần làm</dt>
              <dd className="font-mono font-semibold">{summary.attemptId}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">Trạng thái</dt>
              <dd className="font-semibold">{summary.status}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">Số câu đúng</dt>
              <dd className="font-bold">
                {summary.correctCount} / {summary.totalQuestions}
              </dd>
            </div>
            <div>
              <dt className="text-ink-muted">Điểm phần trăm</dt>
              <dd className="text-lg font-extrabold text-primary">{summary.scorePercent}%</dd>
            </div>
            <div className="sm:col-span-2">
              <dt className="text-ink-muted">Thời gian nộp</dt>
              <dd className="font-semibold">
                {new Date(summary.submittedAt).toLocaleString('vi-VN')}
              </dd>
            </div>
          </dl>
          <div className="mt-6 flex flex-wrap gap-3">
            <Link
              to={`/learner/listening/exercises/attempts/${encodeURIComponent(summary.attemptId)}`}
              className="inline-flex items-center rounded-md border-2 border-border bg-primary px-4 py-2 text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover"
            >
              Xem chi tiết đáp án
            </Link>
            <Link
              to={`/listening/${encodeURIComponent(lessonId)}`}
              className="inline-flex items-center rounded-md border-2 border-border bg-white px-4 py-2 text-sm font-semibold hover:bg-slate-50"
            >
              Quay lại bài nghe
            </Link>
          </div>
        </div>
      </div>
    );
  }

  if (!attempt) {
    return null;
  }

  const answeredCount = attempt.questions.filter(
    (q) => answers[q.position] !== undefined && answers[q.position] !== null,
  ).length;

  return (
    <div className="mx-auto max-w-3xl space-y-6 p-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold text-ink">Làm bài tập nghe</h1>
          <p className="mt-1 text-sm text-ink-muted">
            Đã trả lời {answeredCount} / {attempt.totalQuestions} câu
          </p>
        </div>
        <span className="rounded-md border border-border bg-slate-100 px-3 py-1 text-xs font-bold text-ink">
          {isResumed ? 'Đang tiếp tục lần làm trước' : 'Lần làm mới'}
        </span>
      </header>

      {submitError ? (
        <AttemptErrorAlert
          error={submitError}
          onRetry={() => void handleSubmit()}
          onRestart={() => void beginAttempt()}
        />
      ) : null}

      <div className="space-y-4">
        {attempt.questions.map((question) => (
          <AttemptQuestionCard
            key={question.position}
            question={question}
            selectedChoice={answers[question.position] ?? null}
            onSelect={handleSelect}
            disabled={submitting}
          />
        ))}
      </div>

      <div className="flex items-center justify-between gap-4 border-t border-border pt-4">
        <Link
          to={`/listening/${encodeURIComponent(lessonId)}`}
          className="text-sm font-semibold underline"
        >
          Quay lại bài nghe
        </Link>
        <button
          type="button"
          onClick={() => void handleSubmit()}
          disabled={submitting}
          className="inline-flex items-center rounded-md border-2 border-border bg-primary px-5 py-2.5 text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover disabled:opacity-60"
        >
          {submitting ? 'Đang nộp bài...' : 'Nộp bài'}
        </button>
      </div>
    </div>
  );
}
