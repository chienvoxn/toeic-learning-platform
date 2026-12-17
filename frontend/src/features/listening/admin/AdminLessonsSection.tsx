import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  adminListLessons,
  adminRestoreLesson,
  adminTakedownLesson,
  extractListeningErrorPayload,
} from '@/api/listening';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { getListeningErrorMessage } from '@/features/listening/errors';
import {
  AdminLessonItem,
  LessonScope,
  LessonStatus,
  TakedownReasonCode,
} from '@/types/listening';
import {
  formatBytes,
  formatDateTime,
  isValidUuid,
  SCOPE_LABELS,
  SOURCE_LABELS,
  STATUS_LABELS,
} from './formatters';
import { TakedownDialog } from './TakedownDialog';

const MAX_SEARCH_LENGTH = 120;
const DEBOUNCE_MS = 300;

export function AdminLessonsSection() {
  const queryClient = useQueryClient();

  const [scope, setScope] = useState<LessonScope | ''>('');
  const [status, setStatus] = useState<LessonStatus | ''>('');
  const [ownerInput, setOwnerInput] = useState('');
  const [searchInput, setSearchInput] = useState('');
  const [debouncedSearch, setDebouncedSearch] = useState('');
  const [page, setPage] = useState(0);

  const [takedownTarget, setTakedownTarget] = useState<AdminLessonItem | null>(null);
  const [restoreTarget, setRestoreTarget] = useState<AdminLessonItem | null>(null);
  const [actionFeedback, setActionFeedback] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSearch(searchInput.slice(0, MAX_SEARCH_LENGTH));
      setPage(0);
    }, DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [searchInput]);

  const trimmedOwner = ownerInput.trim();
  const ownerError =
    trimmedOwner.length > 0 && !isValidUuid(trimmedOwner)
      ? 'Mã chủ sở hữu phải đúng định dạng UUID.'
      : null;

  const queryParams = {
    scope: scope || undefined,
    status: status || undefined,
    ownerId: trimmedOwner && !ownerError ? trimmedOwner : undefined,
    q: debouncedSearch.trim() || undefined,
    page,
  };

  const lessonsQuery = useQuery({
    queryKey: ['admin-listening-lessons', queryParams],
    queryFn: () => adminListLessons(queryParams),
    enabled: !ownerError,
  });

  const handleMutationError = (err: unknown) => {
    const payload = extractListeningErrorPayload(err);
    if (payload?.code === 'STALE_VERSION' || payload?.status === 409) {
      void queryClient.invalidateQueries({ queryKey: ['admin-listening-lessons'] });
    }
    setActionFeedback({
      type: 'error',
      message: getListeningErrorMessage(err),
    });
  };

  const takedownMutation = useMutation({
    mutationFn: ({
      id,
      version,
      reasonCode,
      note,
    }: {
      id: string;
      version: number;
      reasonCode: TakedownReasonCode;
      note?: string;
    }) => adminTakedownLesson(id, { version, reasonCode, note }),
    onSuccess: (updated) => {
      setTakedownTarget(null);
      setActionFeedback({
        type: 'success',
        message: `Đã gỡ bài "${updated.title}".`,
      });
      void queryClient.invalidateQueries({ queryKey: ['admin-listening-lessons'] });
    },
    onError: (err) => {
      setTakedownTarget(null);
      handleMutationError(err);
    },
  });

  const restoreMutation = useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) =>
      adminRestoreLesson(id, version),
    onSuccess: (updated) => {
      setRestoreTarget(null);
      setActionFeedback({
        type: 'success',
        message: `Đã khôi phục bài "${updated.title}".`,
      });
      void queryClient.invalidateQueries({ queryKey: ['admin-listening-lessons'] });
    },
    onError: (err) => {
      setRestoreTarget(null);
      handleMutationError(err);
    },
  });

  const data = lessonsQuery.data;
  const items = data?.items ?? [];
  const totalItems = data?.totalItems ?? 0;
  const totalPages = data?.totalPages ?? 0;
  const lastPage = Math.max(0, totalPages - 1);
  const shouldClampPage = data !== undefined && !ownerError && items.length === 0 && page > lastPage;

  useEffect(() => {
    if (shouldClampPage) {
      setPage(lastPage);
    }
  }, [lastPage, shouldClampPage]);

  return (
    <section aria-label="Kiểm duyệt bài nghe" className="space-y-4">
      <div className="grid grid-cols-1 gap-3 rounded-md border border-border bg-surface p-4 md:grid-cols-4">
        <div>
          <label
            htmlFor="admin-filter-scope"
            className="block text-xs font-bold text-ink-muted"
          >
            Phạm vi
          </label>
          <select
            id="admin-filter-scope"
            value={scope}
            onChange={(e) => {
              setScope(e.target.value as LessonScope | '');
              setPage(0);
            }}
            className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
          >
            <option value="">Tất cả phạm vi</option>
            <option value="PRIVATE">Riêng tư (PRIVATE)</option>
            <option value="CATALOG">Thư viện công khai (CATALOG)</option>
          </select>
        </div>

        <div>
          <label
            htmlFor="admin-filter-status"
            className="block text-xs font-bold text-ink-muted"
          >
            Trạng thái
          </label>
          <select
            id="admin-filter-status"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as LessonStatus | '');
              setPage(0);
            }}
            className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
          >
            <option value="">Tất cả trạng thái</option>
            <option value="DRAFT">Bản nháp (DRAFT)</option>
            <option value="PUBLISHED">Đã xuất bản (PUBLISHED)</option>
            <option value="ARCHIVED">Đã lưu trữ (ARCHIVED)</option>
            <option value="TAKEN_DOWN">Đã gỡ bài (TAKEN_DOWN)</option>
            <option value="DELETED">Đã xóa (DELETED)</option>
          </select>
        </div>

        <div>
          <label
            htmlFor="admin-filter-owner"
            className="block text-xs font-bold text-ink-muted"
          >
            Chủ sở hữu (UUID)
          </label>
          <input
            id="admin-filter-owner"
            type="text"
            value={ownerInput}
            onChange={(e) => {
              setOwnerInput(e.target.value);
              setPage(0);
            }}
            placeholder="Nhập UUID chủ sở hữu..."
            className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
          />
          {ownerError && (
            <p role="alert" className="mt-1 text-xs font-semibold text-destructive">
              {ownerError}
            </p>
          )}
        </div>

        <div>
          <label
            htmlFor="admin-filter-search"
            className="block text-xs font-bold text-ink-muted"
          >
            Tìm theo tiêu đề
          </label>
          <input
            id="admin-filter-search"
            type="text"
            maxLength={MAX_SEARCH_LENGTH}
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
            placeholder="Nhập tiêu đề bài nghe..."
            className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
          />
        </div>
      </div>

      {actionFeedback && (
        <div
          role="status"
          className={`rounded-md border px-4 py-3 text-sm font-semibold ${
            actionFeedback.type === 'error'
              ? 'border-destructive bg-destructive/10 text-destructive'
              : 'border-success bg-success/10 text-success-foreground'
          }`}
        >
          {actionFeedback.message}
        </div>
      )}

      {lessonsQuery.isLoading && !ownerError && (
        <div className="rounded-md border border-border bg-surface p-8 text-center text-sm text-ink-muted">
          Đang tải danh sách bài nghe...
        </div>
      )}

      {lessonsQuery.isError && !ownerError && (
        <div
          role="alert"
          className="flex flex-col items-center gap-3 rounded-md border border-destructive bg-destructive/10 p-6 text-center"
        >
          <p className="text-sm font-semibold text-destructive">
            {getListeningErrorMessage(lessonsQuery.error)}
          </p>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => void lessonsQuery.refetch()}
          >
            Thử lại
          </Button>
        </div>
      )}

      {!lessonsQuery.isLoading && !lessonsQuery.isError && !ownerError && items.length === 0 && (
        <div className="rounded-md border border-border bg-surface p-8 text-center text-sm text-ink-muted">
          Không có bài nghe nào phù hợp.
        </div>
      )}

      {!lessonsQuery.isLoading && !lessonsQuery.isError && !ownerError && items.length > 0 && (
        <div className="overflow-x-auto rounded-md border border-border bg-surface">
          <table className="w-full border-collapse text-left text-sm">
            <thead>
              <tr className="border-b-2 border-border bg-background text-xs font-bold uppercase text-ink-muted">
                <th className="px-4 py-3">Tiêu đề</th>
                <th className="px-4 py-3">Phạm vi</th>
                <th className="px-4 py-3">Trạng thái</th>
                <th className="px-4 py-3">Chủ đề</th>
                <th className="px-4 py-3">Trình độ</th>
                <th className="px-4 py-3">Nguồn</th>
                <th className="px-4 py-3">Dung lượng</th>
                <th className="px-4 py-3">Chủ sở hữu</th>
                <th className="px-4 py-3">Cập nhật gần nhất</th>
                <th className="px-4 py-3 text-right">Hành động</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {items.map((item) => {
                const canTakedown =
                  item.status !== 'TAKEN_DOWN' && item.status !== 'DELETED';
                const canRestore = item.status === 'TAKEN_DOWN';
                return (
                  <tr key={item.id} className="hover:bg-background/50">
                    <td className="px-4 py-3 font-semibold text-foreground">
                      {item.title}
                    </td>
                    <td className="px-4 py-3 text-xs font-medium text-foreground">
                      {SCOPE_LABELS[item.scope] ?? item.scope}
                    </td>
                    <td className="px-4 py-3">
                      <Badge
                        variant={
                          item.status === 'TAKEN_DOWN' || item.status === 'DELETED'
                            ? 'destructive'
                            : item.status === 'PUBLISHED'
                              ? 'success'
                              : 'default'
                        }
                      >
                        {STATUS_LABELS[item.status] ?? item.status}
                      </Badge>
                    </td>
                    <td className="px-4 py-3 text-xs text-foreground">{item.topic}</td>
                    <td className="px-4 py-3 text-xs text-foreground">{item.level}</td>
                    <td className="px-4 py-3 text-xs text-foreground">
                      {SOURCE_LABELS[item.source.type] ?? item.source.type}
                    </td>
                    <td className="px-4 py-3 text-xs text-foreground">
                      {item.source.type === 'YOUTUBE'
                        ? '—'
                        : formatBytes(item.sizeBytes)}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-ink-muted">
                      {item.ownerUserId}
                    </td>
                    <td className="px-4 py-3 text-xs text-ink-muted">
                      {formatDateTime(item.updatedAt)}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <div className="flex items-center justify-end gap-2">
                        {canTakedown && (
                          <Button
                            type="button"
                            variant="destructive"
                            size="sm"
                            onClick={() => {
                              setActionFeedback(null);
                              setTakedownTarget(item);
                            }}
                          >
                            Gỡ bài
                          </Button>
                        )}
                        {canRestore && (
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            onClick={() => {
                              setActionFeedback(null);
                              setRestoreTarget(item);
                            }}
                          >
                            Khôi phục
                          </Button>
                        )}
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {totalPages > 0 && !ownerError && !shouldClampPage && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface px-4 py-3 text-sm">
          <span className="text-ink-muted">
            Trang <strong className="text-foreground">{page + 1}</strong> /{' '}
            <strong className="text-foreground">{totalPages}</strong> • Tổng{' '}
            <strong className="text-foreground">{totalItems}</strong> bài nghe
          </span>
          <div className="flex items-center gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Trang trước
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
            >
              Trang sau
            </Button>
          </div>
        </div>
      )}

      {takedownTarget && (
        <TakedownDialog
          lesson={takedownTarget}
          isSubmitting={takedownMutation.isPending}
          onCancel={() => setTakedownTarget(null)}
          onConfirm={(reasonCode, note) =>
            takedownMutation.mutate({
              id: takedownTarget.id,
              version: takedownTarget.version,
              reasonCode,
              note,
            })
          }
        />
      )}

      {restoreTarget && (
        <div
          role="dialog"
          aria-modal="true"
          aria-labelledby="restore-dialog-title"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        >
          <div className="w-full max-w-md rounded-md border border-border bg-surface p-6 shadow-brutal">
            <h3
              id="restore-dialog-title"
              className="text-lg font-extrabold text-foreground"
            >
              Khôi phục bài nghe
            </h3>
            <p className="mt-2 text-sm text-ink-muted">
              Bạn có chắc chắn muốn khôi phục bài nghe{' '}
              <span className="font-semibold text-foreground">
                {restoreTarget.title}
              </span>{' '}
              về trạng thái trước khi gỡ không?
            </p>
            <div className="mt-4 flex items-center justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={restoreMutation.isPending}
                onClick={() => setRestoreTarget(null)}
              >
                Hủy
              </Button>
              <Button
                type="button"
                variant="primary"
                size="sm"
                disabled={restoreMutation.isPending}
                onClick={() =>
                  restoreMutation.mutate({
                    id: restoreTarget.id,
                    version: restoreTarget.version,
                  })
                }
              >
                {restoreMutation.isPending ? 'Đang xử lý...' : 'Xác nhận khôi phục'}
              </Button>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
