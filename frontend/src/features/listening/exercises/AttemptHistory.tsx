import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { getExerciseHistory } from '@/api/listeningExercises';
import { AttemptErrorAlert } from './AttemptErrorAlert';

export function AttemptHistory({ userId }: { userId: string }) {
  const [historyPage, setHistoryPage] = useState(0);
  const [lessonFilter, setLessonFilter] = useState('');
  const [appliedLessonId, setAppliedLessonId] = useState<string | undefined>(undefined);

  const historyQuery = useQuery({
    queryKey: ['listening-exercise-history', userId, appliedLessonId ?? '', historyPage],
    queryFn: () =>
      getExerciseHistory({
        lessonId: appliedLessonId,
        page: historyPage,
      }),
    retry: false,
    gcTime: 0,
  });

  const handleApplyFilter = (e: FormEvent) => {
    e.preventDefault();
    const trimmed = lessonFilter.trim();
    setAppliedLessonId(trimmed.length > 0 ? trimmed : undefined);
    setHistoryPage(0);
  };

  return (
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

      {!historyQuery.isError && historyQuery.data && historyQuery.data.items.length === 0 && (
        <p className="text-sm text-ink-muted">Chưa có lịch sử làm bài nào.</p>
      )}

      {!historyQuery.isError && historyQuery.data && historyQuery.data.items.length > 0 && (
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
  );
}
