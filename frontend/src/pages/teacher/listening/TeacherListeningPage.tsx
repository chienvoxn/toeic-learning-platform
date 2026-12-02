import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Tabs from '@radix-ui/react-tabs';
import { Plus } from 'lucide-react';
import { archiveLesson, deleteLesson, extractListeningErrorPayload, listMyCatalogLessons, listMyLessons, publishLesson, restoreLesson } from '@/api/listening';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Alert } from '@/components/molecules/Alert';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { useAuth } from '@/features/auth/AuthContext';
import { catalogActionLinkClass, CatalogLessonBadges } from '@/features/listening/catalog/CatalogLessonCard';
import { CatalogLifecycleDialog, type ConfirmedCatalogAction } from '@/features/listening/catalog/CatalogLifecycleDialog';
import { CatalogResults, getCatalogErrorMessage, listeningCatalogKey } from '@/features/listening/catalog/CatalogResults';
import { formatListeningDate } from '@/features/listening/format';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import type { CatalogLessonDetail, LessonDetail, LessonScope, PageResult } from '@/types/listening';

const tabs = [
  { status: 'DRAFT', label: 'Nháp' },
  { status: 'PUBLISHED', label: 'Đã xuất bản' },
  { status: 'ARCHIVED', label: 'Đã lưu trữ' },
  { status: 'TAKEN_DOWN', label: 'Bị gỡ' },
] as const;
type CatalogStatus = (typeof tabs)[number]['status'];
type CatalogAction = ConfirmedCatalogAction | 'publish' | 'restore';
type TeacherLesson = LessonDetail | CatalogLessonDetail;
type LessonAction = { action: CatalogAction; lesson: TeacherLesson };

const actionMessages: Record<CatalogAction, string> = {
  publish: 'Đã xuất bản bài nghe.',
  archive: 'Đã lưu trữ bài nghe.',
  restore: 'Đã khôi phục bài nghe.',
  delete: 'Đã xóa bài nghe.',
};

export function TeacherListeningPage() {
  return <WithListeningQueryClient><TeacherListeningContent /></WithListeningQueryClient>;
}

function TeacherListeningContent() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const [scope, setScope] = useState<LessonScope>('PRIVATE');
  const [status, setStatus] = useState<CatalogStatus>('DRAFT');
  const [page, setPage] = useState(0);
  const [confirmation, setConfirmation] = useState<{ action: ConfirmedCatalogAction; lesson: TeacherLesson } | null>(null);
  const [feedback, setFeedback] = useState<{ type: 'success' | 'error'; message: string } | null>(null);
  const ownerKey = ['listening', 'lessons', 'mine', 'CATALOG', user?.userId] as const;
  const query = useQuery<PageResult<TeacherLesson>>({
    queryKey: ['listening', 'lessons', 'mine', scope, user?.userId, status, page],
    queryFn: () => scope === 'CATALOG'
      ? listMyCatalogLessons({ status, page })
      : listMyLessons({ scope, status, page }),
    retry: false,
  });

  function refreshLesson(id: string) {
    return Promise.all([
      queryClient.invalidateQueries({ queryKey: ownerKey }),
      queryClient.invalidateQueries({ queryKey: listeningCatalogKey }),
      queryClient.invalidateQueries({ queryKey: ['listening', 'lesson', id] }),
    ]);
  }

  const mutation = useMutation({
    mutationFn: async ({ action, lesson }: LessonAction) => {
      const { id, version } = lesson;
      switch (action) {
        case 'publish': return publishLesson(id, version);
        case 'archive': return archiveLesson(id, version);
        case 'restore': return restoreLesson(id, version);
        case 'delete': return deleteLesson(id);
      }
    },
    onSuccess: async (_, { action, lesson }) => {
      setConfirmation(null);
      setFeedback({ type: 'success', message: actionMessages[action] });
      await Promise.all([
        refreshLesson(lesson.id),
        ...(action === 'delete' ? [
          queryClient.invalidateQueries({ queryKey: ['listening', 'quota'] }),
          queryClient.invalidateQueries({ queryKey: ['listening', 'transcript', lesson.id] }),
        ] : []),
      ]);
    },
    onError: async (error, { lesson }) => {
      setConfirmation(null);
      const payload = extractListeningErrorPayload(error);
      if (payload?.status === 409 && payload.code === 'STALE_VERSION') {
        setFeedback({ type: 'error', message: 'Bài nghe đã được cập nhật ở nơi khác. Danh sách đang được tải lại. Vui lòng thử lại sau khi tải xong.' });
        await refreshLesson(lesson.id);
        return;
      }
      setFeedback({ type: 'error', message: getCatalogErrorMessage(error) });
    },
  });

  function requestAction(action: CatalogAction, lesson: TeacherLesson) {
    setFeedback(null);
    if (action === 'archive' || action === 'delete') {
      setConfirmation({ action, lesson });
      return;
    }
    mutation.mutate({ action, lesson });
  }

  return (
    <div className="space-y-6">
      <PageHeroBanner title="Bài nghe của tôi" description="Xem bài nghe cá nhân và quản lý bài nghe trong thư viện công khai."
        actions={<Link to="/teacher/listening/new" className={catalogActionLinkClass}><Plus className="h-4 w-4" aria-hidden="true" /> Tạo bài mới</Link>} />
      <label className="flex flex-wrap items-center gap-2 text-sm font-bold">
        Phạm vi bài nghe
        <select value={scope} onChange={(event) => { setScope(event.target.value as LessonScope); setPage(0); }}
          className="min-h-10 rounded-md border border-border bg-surface px-3 text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring">
          <option value="PRIVATE">Cá nhân</option>
          <option value="CATALOG">Thư viện công khai</option>
        </select>
      </label>
      {feedback && <Alert type={feedback.type}>{feedback.message}</Alert>}
      <Tabs.Root value={status} onValueChange={(value) => { setStatus(value as CatalogStatus); setPage(0); }}
        activationMode="manual" className="space-y-6">
        <Tabs.List className="flex flex-wrap gap-2" aria-label="Trạng thái bài nghe">
          {tabs.map((tab) => (
            <Tabs.Trigger asChild key={tab.status} value={tab.status}>
              <Button variant={status === tab.status ? 'primary' : 'outline'}>{tab.label}</Button>
            </Tabs.Trigger>
          ))}
        </Tabs.List>
        {tabs.map((tab) => (
          <Tabs.Content key={tab.status} value={tab.status}>
            {status === tab.status && (
              <CatalogResults data={query.data} isLoading={query.isLoading} isError={query.isError} error={query.error}
                refetch={() => void query.refetch()} onPageChange={setPage}
                emptyTitle="Chưa có bài nghe ở trạng thái này" emptyDescription="Hãy đổi phạm vi hoặc chọn trạng thái khác.">
                <ul className="space-y-4">
                  {query.data?.items.map((lesson) => (
                    <li key={lesson.id}>
                      <TeacherLessonCard lesson={lesson} isPending={mutation.isPending} onAction={requestAction} />
                    </li>
                  ))}
                </ul>
              </CatalogResults>
            )}
          </Tabs.Content>
        ))}
      </Tabs.Root>
      <CatalogLifecycleDialog action={confirmation?.action} title={confirmation?.lesson.title}
        isPending={mutation.isPending} onClose={() => { if (!mutation.isPending) setConfirmation(null); }}
        onConfirm={() => { if (confirmation) mutation.mutate(confirmation); }} />
    </div>
  );
}

function TeacherLessonCard({ lesson, isPending, onAction }: {
  lesson: TeacherLesson;
  isPending: boolean;
  onAction: (action: CatalogAction, lesson: TeacherLesson) => void;
}) {
  const { status, id, title, topic, level, updatedAt } = lesson;
  const statusLabel = status === 'TAKEN_DOWN' ? 'Bị quản trị viên gỡ' : tabs.find((tab) => tab.status === status)?.label;
  const isMissingMetadata = !topic || !level;
  return (
    <Card>
      <CardHeader className="pb-3">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <CardTitle className="min-w-0 break-words">{title}</CardTitle>
          <Badge variant="outline">{statusLabel}</Badge>
        </div>
        <CatalogLessonBadges {...lesson} />
        <p className="text-xs text-ink-muted">Cập nhật <time dateTime={updatedAt}>{formatListeningDate(updatedAt)}</time></p>
      </CardHeader>
      {lesson.scope === 'CATALOG' && <CardContent className="space-y-2">
        <div className="flex flex-wrap items-center gap-2">
          {(status === 'DRAFT' || status === 'PUBLISHED') && (
            <Link className="inline-flex h-8 items-center rounded-md border border-border bg-surface px-3 text-xs font-bold hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              to={`/teacher/listening/${encodeURIComponent(id)}/edit`}>Chỉnh sửa</Link>
          )}
          {status === 'DRAFT' && <Button type="button" size="sm" disabled={isPending || isMissingMetadata}
            onClick={() => onAction('publish', lesson)}>Xuất bản</Button>}
          {status === 'PUBLISHED' && <Button type="button" size="sm" variant="outline" disabled={isPending}
            onClick={() => onAction('archive', lesson)}>Lưu trữ</Button>}
          {status === 'ARCHIVED' && <Button type="button" size="sm" disabled={isPending}
            onClick={() => onAction('restore', lesson)}>Khôi phục</Button>}
          <Button type="button" variant="outline" size="sm" disabled={isPending} onClick={() => onAction('delete', lesson)}>Xóa</Button>
        </div>
        {status === 'DRAFT' && isMissingMetadata && <p className="text-xs text-ink-muted">Cần chọn chủ đề và trình độ trước khi xuất bản.</p>}
      </CardContent>}
    </Card>
  );
}
