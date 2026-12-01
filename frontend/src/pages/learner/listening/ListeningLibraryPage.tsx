import { useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Headphones, Plus, RefreshCw } from 'lucide-react';
import {
  deleteLesson,
  getQuota,
  listMyLessons,
  listMyProgress,
} from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { QuizCardSkeleton } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';
import { EmptyState } from '@/components/molecules/EmptyState';
import { Pagination } from '@/components/molecules/Pagination';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { useAuth } from '@/features/auth/AuthContext';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { LessonCard } from '@/features/listening/LessonCard';
import { QuotaCard } from '@/features/listening/QuotaCard';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { LessonDetail, ListeningProgress } from '@/types/listening';

export function ListeningLibraryPage() {
  return (
    <WithListeningQueryClient>
      <ListeningLibraryPageContent />
    </WithListeningQueryClient>
  );
}

function ListeningLibraryPageContent() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { hasPermission, isLoading: authLoading } = useAuth();
  const [page, setPage] = useState(0);
  const [lessonToDelete, setLessonToDelete] = useState<LessonDetail | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const canWriteListening =
    hasPermission('listening:private:write') || hasPermission('content:write');

  const lessonsQuery = useQuery({
    queryKey: ['listening', 'lessons', 'mine', page],
    queryFn: () => listMyLessons({ scope: 'PRIVATE', page }),
  });

  const quotaQuery = useQuery({
    queryKey: ['listening', 'quota'],
    queryFn: () => getQuota(),
  });

  const progressQuery = useQuery({
    queryKey: ['listening', 'progress', 'mine'],
    queryFn: () => listMyProgress(0),
  });

  const progressMap = useMemo(() => {
    const map = new Map<string, ListeningProgress>();
    for (const item of progressQuery.data?.items ?? []) {
      map.set(item.lessonId, item);
    }
    return map;
  }, [progressQuery.data]);

  const deleteMutation = useMutation({
    mutationFn: (lessonId: string) => deleteLesson(lessonId),
    onSuccess: async () => {
      setActionError(null);
      setLessonToDelete(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['listening', 'lessons'] }),
        queryClient.invalidateQueries({ queryKey: ['listening', 'quota'] }),
        queryClient.invalidateQueries({ queryKey: ['listening', 'progress'] }),
      ]);
    },
    onError: (error) => {
      setActionError(getListeningErrorMessage(error));
    },
  });

  const lessonsPage = lessonsQuery.data;
  const totalPages = lessonsPage
    ? Math.max(1, Math.ceil(lessonsPage.total / lessonsPage.size))
    : 1;

  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title="Thư viện video của tôi"
        description="Quản lý bài luyện nghe cá nhân từ video MP4 hoặc liên kết YouTube, theo dõi tiến độ và ghi chú theo mốc thời gian."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to="/learner/listening/stats"
              className="inline-flex items-center justify-center gap-2 h-10 px-4 rounded-md border-2 border-border bg-white text-sm font-bold text-ink shadow-brutal-sm hover:bg-slate-50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              Thống kê luyện nghe
            </Link>
            <Link
              to="/learner/listening/new"
              className="inline-flex items-center justify-center gap-2 h-10 px-4 rounded-md border-2 border-border bg-primary text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              <Plus className="h-4 w-4" aria-hidden="true" />
              Thêm video
            </Link>
          </div>
        }
      />

      {!authLoading && !canWriteListening && (
        <Alert type="warning" title="Cần làm mới phiên đăng nhập để tạo bài nghe">
          Tài khoản của bạn chưa có quyền <code className="font-mono font-bold">listening:private:write</code> trong token hiện tại. Vui lòng{' '}
          <strong className="font-extrabold">ĐĂNG NHẬP LẠI</strong> để nhận quyền mới trước khi tải video hoặc tạo bài nghe.
        </Alert>
      )}

      <QuotaCard
        quota={quotaQuery.data}
        isLoading={quotaQuery.isLoading}
        isError={quotaQuery.isError}
        errorMessage={quotaQuery.error ? getListeningErrorMessage(quotaQuery.error) : undefined}
        onRetry={() => void quotaQuery.refetch()}
      />

      {actionError && (
        <Alert type="error" title="Không thể xóa bài nghe">
          {actionError}
        </Alert>
      )}

      {lessonsQuery.isLoading && (
        <div
          className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5"
          aria-label="Đang tải danh sách bài nghe"
        >
          <QuizCardSkeleton />
          <QuizCardSkeleton />
          <QuizCardSkeleton />
        </div>
      )}

      {lessonsQuery.isError && (
        <Alert type="error" title="Không thể tải danh sách bài nghe">
          <div className="space-y-3">
            <p>{getListeningErrorMessage(lessonsQuery.error)}</p>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void lessonsQuery.refetch()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Thử lại
            </Button>
          </div>
        </Alert>
      )}

      {!lessonsQuery.isLoading &&
        !lessonsQuery.isError &&
        lessonsPage &&
        lessonsPage.items.length === 0 && (
          <EmptyState
            icon={Headphones}
            title="Chưa có bài nghe cá nhân nào"
            description="Hãy tải lên tệp MP4 hoặc thêm liên kết YouTube để bắt đầu luyện nghe với tốc độ, lặp A-B, transcript và ghi chú cá nhân."
            actionText="Thêm video đầu tiên"
            onAction={() => navigate('/learner/listening/new')}
          />
        )}

      {!lessonsQuery.isLoading &&
        !lessonsQuery.isError &&
        lessonsPage &&
        lessonsPage.items.length > 0 && (
          <div className="space-y-4">
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5">
              {lessonsPage.items.map((lesson) => (
                <LessonCard
                  key={lesson.id}
                  lesson={lesson}
                  progress={progressMap.get(lesson.id)}
                  isDeleting={
                    deleteMutation.isPending && lessonToDelete?.id === lesson.id
                  }
                  onRequestDelete={(target) => {
                    setActionError(null);
                    setLessonToDelete(target);
                  }}
                />
              ))}
            </div>

            {totalPages > 1 && (
              <div className="rounded-lg border-[1.5px] border-border overflow-hidden">
                <Pagination
                  currentPage={lessonsPage.page}
                  totalPages={totalPages}
                  totalItems={lessonsPage.total}
                  pageSize={lessonsPage.size}
                  onPageChange={(nextPage) => setPage(nextPage)}
                />
              </div>
            )}
          </div>
        )}

      <ConfirmDialog
        isOpen={Boolean(lessonToDelete)}
        onClose={() => {
          if (!deleteMutation.isPending) {
            setLessonToDelete(null);
          }
        }}
        onConfirm={() => {
          if (lessonToDelete) {
            deleteMutation.mutate(lessonToDelete.id);
          }
        }}
        title="Xác nhận xóa bài nghe"
        description={
          lessonToDelete
            ? `Bạn có chắc muốn xóa bài nghe "${lessonToDelete.title}"? Nếu là video MP4 tải lên, tệp media và dung lượng đã sử dụng sẽ được hoàn trả.`
            : ''
        }
        confirmText="Xóa bài nghe"
        cancelText="Hủy bỏ"
        variant="destructive"
        isLoading={deleteMutation.isPending}
      />
    </div>
  );
}
