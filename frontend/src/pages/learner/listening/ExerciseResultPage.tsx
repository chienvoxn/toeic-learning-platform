import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  extractExerciseAttemptError,
  getExerciseAttempt,
  getExerciseHistory,
} from '@/api/listeningExercises';
import { useAuth } from '@/features/auth/AuthContext';
import { AttemptErrorAlert } from '@/features/listening/exercises/AttemptErrorAlert';
import type { ExerciseChoice } from '@/types/listeningExercises';

const ATTEMPT_DETAIL_KEY = 'listening-exercise-attempt';
const CHOICE_KEYS: ExerciseChoice[] = ['A', 'B', 'C', 'D'];

export function ExerciseResultPage() {
  const { attemptId } = useParams<{ attemptId: string }>();
  const queryClient = useQueryClient();
  const { isAuthenticated, user } = useAuth();

  const [historyPage, setHistoryPage] = useState(0);
  const [lessonFilter, setLessonFilter] = useState('');
  const [appliedLessonId, setAppliedLessonId] = useState<string | undefined>(undefined);

  const detailQuery = useQuery({
    queryKey: [ATTEMPT_DETAIL_KEY, attemptId],
    queryFn: () => getExerciseAttempt(attemptId!),
    enabled: Boolean(attemptId) && isAuthenticated,
    retry: false,
    gcTime: 0,
  });

  const historyQuery = useQuery({
    queryKey: ['listening-exercise-history', appliedLessonId ?? '', historyPage],
    queryFn: () =>
      getExerciseHistory({
        lessonId: appliedLessonId,
        page: historyPage,
      }),
    enabled: isAuthenticated,
    retry: false,
  });

  // AT-X44: Clear cached attempt details immediately when 401/404/503 occurs
  useEffect(() => {
    if (!detailQuery.isError || !attemptId) return;
    const { status } = extractExerciseAttemptError(detailQuery.error);
    if (status === 401 || status === 404 || status === 503) {
      queryClient.setQueryData([ATTEMPT_DETAIL_KEY, attemptId], undefined);
      queryClient.removeQueries({ queryKey: [ATTEMPT_DETAIL_KEY, attemptId] });
    }
  }, [attemptId, detailQuery.error, detailQuery.isError, queryClient]);

  // AT-X44: Clear cached attempt details on logout or account change
  useEffect(() => {
    if (!isAuthenticated) {
      queryClient.removeQueries({ queryKey: [ATTEMPT_DETAIL_KEY] });
    }
  }, [isAuthenticated, user?.userId, queryClient]);

  const handleApplyFilter = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = lessonFilter.trim();
    setAppliedLessonId(trimmed.length > 0 ? trimmed : undefined);
    setHistoryPage(0);
  };

  const detail = detailQuery.isError ? undefined : detailQuery.data;

  return (
    <div className="mx-auto max-w-4xl space-y-8 p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-extrabold text-ink">Kết quả bài tập nghe</h1>
        <Link
          to="/learner/listening/stats"
          className="text-sm font-semibold underline hover:text-primary"
        >
          Xem thống kê luyện nghe
        </Link>
      </div>

      {detailQuery.isLoading && (
        <div className="h-40 animate-pulse rounded-lg bg-slate-200" aria-busy="true" />
      )}

      {detailQuery.isError && (
        <AttemptErrorAlert
          error={detailQuery.error}
          onRetry={() => void detailQuery.refetch()}
        />
      )}

      {detail && detail.status === 'IN_PROGRESS' && (
        <div className="rounded-lg border-2 border-amber-500 bg-amber-50 p-4 text-amber-900">
          <p className="font-bold">Lần làm bài này chưa được nộp.</p>
          <p className="mt-1 text-sm">
            Hạn hoàn thành: {new Date(detail.expiresAt).toLocaleString('vi-VN')}
          </p>
        </div>
      )}

      {detail && detail.status === 'SUBMITTED' && (
        <section className="space-y-6">
          <div className="rounded-lg border-2 border-border bg-card p-5 shadow-brutal-sm">
            <h2 className="text-lg font-bold text-ink">{detail.lessonTitle}</h2>
            <dl className="mt-3 grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
              <div>
                <dt className="text-ink-muted">Số câu đúng</dt>
                <dd className="font-bold">
                  {detail.correctCount} / {detail.totalQuestions}
                </dd>
              </div>
              <div>
                <dt className="text-ink-muted">Điểm</dt>
                <dd className="text-lg font-extrabold text-primary">{detail.scorePercent}%</dd>
              </div>
              <div>
                <dt className="text-ink-muted">Bắt đầu</dt>
                <dd>{new Date(detail.startedAt).toLocaleString('vi-VN')}</dd>
              </div>
              <div>
                <dt className="text-ink-muted">Nộp bài</dt>
                <dd>{new Date(detail.submittedAt).toLocaleString('vi-VN')}</dd>
              </div>
            </dl>
          </div>

          <div className="space-y-4">
            <h3 className="text-lg font-bold text-ink">Chi tiết từng câu</h3>
            {detail.questions.map((q) => {
              const availableChoices = CHOICE_KEYS.filter(
                (key) => typeof q.options[key] === 'string' && q.options[key]!.length > 0,
              );
              return (
                <article
                  key={q.position}
                  className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm"
                >
                  <div className="flex items-start justify-between gap-2">
                    <h4 className="font-bold text-ink">
                      Câu {q.position}: {q.prompt}
                    </h4>
                    <span
                      className={`shrink-0 rounded px-2 py-0.5 text-xs font-bold ${
                        q.isCorrect
                          ? 'bg-emerald-100 text-emerald-800'
                          : 'bg-red-100 text-red-800'
                      }`}
                    >
                      {q.isCorrect ? 'Đúng' : 'Sai'}
                    </span>
                  </div>
                  <ul className="mt-2 space-y-1 text-sm">
                    {availableChoices.map((key) => (
                      <li key={key} className="flex items-center gap-2">
                        <span className="font-bold">{key}.</span>
                        <span>{q.options[key]}</span>
                        {q.correctChoice === key && (
                          <span className="rounded bg-emerald-100 px-1.5 py-0.5 text-xs font-semibold text-emerald-800">
                            Đáp án đúng
                          </span>
                        )}
                        {q.chosen === key && (
                          <span className="rounded bg-slate-200 px-1.5 py-0.5 text-xs font-semibold text-ink">
                            Bạn chọn
                          </span>
                        )}
                      </li>
                    ))}
                  </ul>
                  {q.chosen === null && (
                    <p className="mt-2 text-xs font-semibold text-amber-700">
                      Bạn đã bỏ trống câu này.
                    </p>
                  )}
                  {q.explanation && (
                    <p className="mt-2 rounded bg-slate-50 p-2.5 text-sm text-ink">
                      <span className="font-semibold">Giải thích: </span>
                      {q.explanation}
                    </p>
                  )}
                </article>
              );
            })}
          </div>
        </section>
      )}

      <section className="space-y-4 border-t border-border pt-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-xl font-extrabold text-ink">Lịch sử làm bài</h2>
          <form onSubmit={handleApplyFilter} className="flex items-center gap-2">
            <label htmlFor="history-lesson-filter" className="sr-only">
              Lọc theo mã bài nghe
            </label>
            <input
              id="history-lesson-filter"
              type="text"
              value={lessonFilter}
              onChange={(e) => setLessonFilter(e.target.value)}
              placeholder="Lọc theo mã bài (UUID)..."
              className="rounded-md border-2 border-border bg-white px-3 py-1.5 text-sm"
            />
            <button
              type="submit"
              className="rounded-md border-2 border-border bg-white px-3 py-1.5 text-sm font-semibold hover:bg-slate-50"
            >
              Lọc
            </button>
          </form>
        </div>

        {historyQuery.isLoading && (
          <div className="h-24 animate-pulse rounded-lg bg-slate-200" aria-busy="true" />
        )}

        {historyQuery.isError && (
          <AttemptErrorAlert
            error={historyQuery.error}
            onRetry={() => void historyQuery.refetch()}
          />
        )}

        {historyQuery.data && historyQuery.data.items.length === 0 && (
          <p className="text-sm text-ink-muted">Chưa có lịch sử làm bài nào.</p>
        )}

        {historyQuery.data && historyQuery.data.items.length > 0 && (
          <div className="space-y-3">
            <ul className="space-y-2">
              {historyQuery.data.items.map((item) => (
                <li
                  key={item.attemptId}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-lg border-2 border-border bg-card p-3 text-sm"
                >
                  <div>
                    <p className="font-bold text-ink">{item.lessonTitle}</p>
                    <p className="text-xs text-ink-muted">
                      Nộp lúc: {new Date(item.submittedAt).toLocaleString('vi-VN')}
                    </p>
                  </div>
                  <div className="flex items-center gap-4">
                    <span className="font-bold">
                      {item.correctCount}/{item.totalQuestions} ({item.scorePercent}%)
                    </span>
                    <Link
                      to={`/learner/listening/exercises/attempts/${encodeURIComponent(item.attemptId)}`}
                      className="font-semibold text-primary underline"
                    >
                      Xem chi tiết
                    </Link>
                  </div>
                </li>
              ))}
            </ul>

            <div className="flex items-center justify-between text-sm">
              <span>
                Trang {historyQuery.data.page + 1} · Tổng {historyQuery.data.total} lần làm (cỡ trang{' '}
                {historyQuery.data.size})
              </span>
              <div className="flex gap-2">
                <button
                  type="button"
                  disabled={historyPage === 0}
                  onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                  className="rounded border border-border px-3 py-1 font-semibold disabled:opacity-50"
                >
                  Trước
                </button>
                <button
                  type="button"
                  disabled={
                    (historyQuery.data.page + 1) * historyQuery.data.size >=
                    historyQuery.data.total
                  }
                  onClick={() => setHistoryPage((p) => p + 1)}
                  className="rounded border border-border px-3 py-1 font-semibold disabled:opacity-50"
                >
                  Sau
                </button>
              </div>
            </div>
          </div>
        )}
      </section>
    </div>
  );
}
