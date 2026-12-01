import { Link, Navigate, useLocation, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getLesson } from '@/api/listening';
import { Card, CardContent, CardFooter, CardHeader } from '@/components/atoms/Card';
import { useAuth } from '@/features/auth/AuthContext';
import { catalogActionLinkClass } from '@/features/listening/catalog/CatalogLessonCard';

export function ListeningCatalogDetailPage() {
  const { isAuthenticated, isLoading } = useAuth();
  const { lessonId } = useParams();
  const { pathname, search, hash } = useLocation();

  const lessonQuery = useQuery({
    queryKey: ['listening-catalog-detail', lessonId],
    queryFn: () => getLesson(lessonId!),
    enabled: Boolean(lessonId) && !isLoading && !isAuthenticated,
    retry: false,
  });

  if (isLoading) return <p role="status" className="p-6 text-center">Đang kiểm tra phiên đăng nhập…</p>;
  if (isAuthenticated && lessonId) {
    return <Navigate replace to={`/learner/listening/${encodeURIComponent(lessonId)}`} />;
  }

  const hasExercises = lessonQuery.data?.exercises?.available === true;
  const exerciseTarget = lessonId
    ? `/learner/listening/exercises/${encodeURIComponent(lessonId)}`
    : '/learner/listening';

  return (
    <div className="mx-auto max-w-xl px-4 py-12 sm:px-6">
      <Card>
        <CardHeader><h1 className="text-2xl font-extrabold tracking-tight">Đăng nhập để nghe bài này</h1></CardHeader>
        <CardContent><p className="text-sm text-ink-muted">Sau khi đăng nhập, bạn sẽ được đưa trở lại bài nghe này.</p></CardContent>
        <CardFooter className="flex flex-wrap gap-4">
          <Link className={catalogActionLinkClass} to={`/login?redirect=${encodeURIComponent(pathname + search + hash)}`}>Đăng nhập</Link>
          {hasExercises && lessonId && (
            <Link
              className={catalogActionLinkClass}
              to={`/login?redirect=${encodeURIComponent(exerciseTarget)}`}
            >
              Làm bài tập
            </Link>
          )}
          <Link className="text-sm font-bold underline" to="/listening">Quay lại thư viện</Link>
        </CardFooter>
      </Card>
    </div>
  );
}
