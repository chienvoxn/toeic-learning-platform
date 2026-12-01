import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  extractExerciseAttemptError,
  getExerciseAttempt,
} from '@/api/listeningExercises';
import { useAuth } from '@/features/auth/AuthContext';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { AttemptErrorAlert } from '@/features/listening/exercises/AttemptErrorAlert';
import { AttemptHistory } from '@/features/listening/exercises/AttemptHistory';
import type { ExerciseChoice } from '@/types/listeningExercises';

const ATTEMPT_DETAIL_KEY = 'listening-exercise-attempt';
const CHOICE_KEYS: ExerciseChoice[] = ['A', 'B', 'C', 'D'];

export function ExerciseResultPage() {
  const { isAuthenticated, user } = useAuth();
  if (!isAuthenticated || !user) return null;

  return (
    <WithListeningQueryClient>
      <ExerciseResultContent key={user.userId} userId={user.userId} />
    </WithListeningQueryClient>
  );
}

function ExerciseResultContent({ userId }: { userId: string }) {
  const { attemptId } = useParams<{ attemptId: string }>();
  const queryClient = useQueryClient();

  const detailQuery = useQuery({
    queryKey: [ATTEMPT_DETAIL_KEY, attemptId, userId],
    queryFn: async ({ queryKey, signal }) => {
      try {
        return await getExerciseAttempt(attemptId!, signal);
      } catch (error) {
        const { status } = extractExerciseAttemptError(error);
        if (status === 401 || status === 404 || status === 503) {
          // Keep the query for manual retry, but discard its previous response.
          queryClient.getQueryCache().find({ queryKey })?.setState({ data: undefined });
        }
        throw error;
      }
    },
    enabled: Boolean(attemptId),
    retry: false,
    gcTime: 0,
    staleTime: 0,
    refetchOnWindowFocus: true,
  });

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

      <AttemptHistory userId={userId} />
    </div>
  );
}
