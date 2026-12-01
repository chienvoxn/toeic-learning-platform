import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getExerciseStats } from '@/api/listeningExercises';
import { useAuth } from '@/features/auth/AuthContext';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { AttemptErrorAlert } from '@/features/listening/exercises/AttemptErrorAlert';
import { AttemptHistory } from '@/features/listening/exercises/AttemptHistory';
import { StatsTrendChart } from '@/features/listening/exercises/StatsTrendChart';

export function ListeningStatsPage() {
  const { isAuthenticated, user } = useAuth();
  if (!isAuthenticated || !user) return null;

  return (
    <WithListeningQueryClient>
      <ListeningStatsContent key={user.userId} userId={user.userId} />
    </WithListeningQueryClient>
  );
}

function ListeningStatsContent({ userId }: { userId: string }) {
  const statsQuery = useQuery({
    queryKey: ['listening-exercise-stats', userId],
    queryFn: getExerciseStats,
    retry: false,
    gcTime: 0,
  });

  return (
    <div className="mx-auto max-w-4xl space-y-6 p-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-extrabold text-ink">Thống kê luyện nghe</h1>
          <p className="mt-1 text-sm text-ink-muted">
            Tổng hợp kết quả các bài tập nghe đã nộp (tính trên các lần làm còn được lưu).
          </p>
        </div>
        <Link
          to="/learner/listening"
          className="text-sm font-semibold underline hover:text-primary"
        >
          Quay lại thư viện nghe
        </Link>
      </header>

      {statsQuery.isLoading && (
        <div className="h-40 animate-pulse rounded-lg bg-slate-200" aria-busy="true" />
      )}

      {statsQuery.isError && (
        <AttemptErrorAlert
          error={statsQuery.error}
          onRetry={() => void statsQuery.refetch()}
        />
      )}

      {statsQuery.data && (
        <>
          <div className="rounded-md border border-border bg-slate-50 px-4 py-2 text-xs text-ink-muted">
            Phạm vi: tính trên các lần làm còn được lưu (tối đa{' '}
            {statsQuery.data.scope.maxSubmittedPerLesson} lần/bài).
          </div>

          {statsQuery.data.attemptCount === 0 || statsQuery.data.averageScorePercent === null ? (
            <div className="rounded-lg border-2 border-border bg-card p-6 text-center">
              <p className="font-bold text-ink">Bạn chưa có lần làm bài tập nghe nào được lưu.</p>
              <p className="mt-1 text-sm text-ink-muted">
                Hãy mở một bài nghe trong danh mục và hoàn thành bài tập để xem thống kê.
              </p>
              <Link
                to="/listening"
                className="mt-4 inline-flex items-center rounded-md border-2 border-border bg-primary px-4 py-2 text-sm font-bold text-primary-foreground"
              >
                Khám phá bài nghe
              </Link>
            </div>
          ) : (
            <div className="space-y-6">
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                <div className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                  <p className="text-xs font-semibold text-ink-muted">Tổng số lần làm</p>
                  <p className="mt-1 text-2xl font-extrabold text-ink">
                    {statsQuery.data.attemptCount}
                  </p>
                </div>
                <div className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                  <p className="text-xs font-semibold text-ink-muted">Số bài đã luyện</p>
                  <p className="mt-1 text-2xl font-extrabold text-ink">
                    {statsQuery.data.lessonsPracticed}
                  </p>
                </div>
                <div className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                  <p className="text-xs font-semibold text-ink-muted">Điểm trung bình</p>
                  <p className="mt-1 text-2xl font-extrabold text-primary">
                    {statsQuery.data.averageScorePercent}%
                  </p>
                </div>
              </div>

              <section className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                <h2 className="mb-3 text-lg font-bold text-ink">Xu hướng điểm số</h2>
                <StatsTrendChart points={statsQuery.data.trend} />
              </section>

              <section className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                <h2 className="mb-3 text-lg font-bold text-ink">Điểm cao nhất theo bài</h2>
                {statsQuery.data.bestByLesson.length === 0 ? (
                  <p className="text-sm text-ink-muted">Chưa có dữ liệu.</p>
                ) : (
                  <ul className="space-y-2 text-sm">
                    {statsQuery.data.bestByLesson.map((item) => (
                      <li
                        key={item.lessonId}
                        className="flex items-center justify-between border-b border-border pb-2 last:border-b-0 last:pb-0"
                      >
                        <span className="font-semibold text-ink">{item.lessonTitle}</span>
                        <span className="font-bold text-primary">
                          {item.bestScorePercent}% ({item.retainedAttempts} lần)
                        </span>
                      </li>
                    ))}
                  </ul>
                )}
              </section>

              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <section className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                  <h2 className="mb-3 text-base font-bold text-ink">Theo chủ đề</h2>
                  <ul className="space-y-2 text-sm">
                    {statsQuery.data.byTopic.map((item) => (
                      <li key={item.topic} className="flex items-center justify-between">
                        <span>{item.topic}</span>
                        <span className="font-semibold">
                          {item.averageScorePercent ?? 0}% ({item.attemptCount} lần)
                        </span>
                      </li>
                    ))}
                  </ul>
                </section>

                <section className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm">
                  <h2 className="mb-3 text-base font-bold text-ink">Theo trình độ</h2>
                  <ul className="space-y-2 text-sm">
                    {statsQuery.data.byLevel.map((item) => (
                      <li key={item.level} className="flex items-center justify-between">
                        <span>{item.level === 'UNSPECIFIED' ? 'Chưa phân loại (UNSPECIFIED)' : item.level}</span>
                        <span className="font-semibold">
                          {item.averageScorePercent ?? 0}% ({item.attemptCount} lần)
                        </span>
                      </li>
                    ))}
                  </ul>
                </section>
              </div>
            </div>
          )}
        </>
      )}
      <AttemptHistory userId={userId} />
    </div>
  );
}
