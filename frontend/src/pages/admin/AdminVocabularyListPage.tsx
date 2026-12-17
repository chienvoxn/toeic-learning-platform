import { useState, FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  getAdminVocabularyDecks,
  getAdminVocabularyUserUsage,
} from '@/api/vocabulary';
import { formatVocabularyError } from '@/features/teacher/vocabulary/vocabularyErrors';
import { AdminModerationScope } from '@/types/vocabulary';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Input } from '@/components/atoms/Input';
import { Select } from '@/components/atoms/Select';
import {
  Search,
  RefreshCw,
  ChevronLeft,
  ChevronRight,
  UserCheck,
  AlertCircle,
  BookOpen,
} from 'lucide-react';

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const PAGE_SIZE = 20;

function formatShortOwnerId(ownerId?: string | null): string {
  if (!ownerId) return 'Hệ thống';
  return `${ownerId.slice(0, 8)}…`;
}

function formatDate(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString('vi-VN', {
    dateStyle: 'short',
    timeStyle: 'short',
  });
}

function getStatusBadgeVariant(
  status: string
): 'success' | 'warning' | 'destructive' | 'secondary' {
  if (status === 'ACTIVE') return 'success';
  if (status === 'ARCHIVED') return 'warning';
  if (status === 'REMOVED') return 'destructive';
  return 'secondary';
}

export function AdminVocabularyListPage() {
  const [scope, setScope] = useState<AdminModerationScope>('PUBLIC');
  const [status, setStatus] = useState<string>('');
  const [searchInput, setSearchInput] = useState<string>('');
  const [appliedQuery, setAppliedQuery] = useState<string>('');
  const [page, setPage] = useState<number>(0);

  // User quota lookup state
  const [usageInput, setUsageInput] = useState<string>('');
  const [usageValidationError, setUsageValidationError] = useState<string | null>(
    null
  );
  const [queriedUserId, setQueriedUserId] = useState<string | null>(null);

  const decksQuery = useQuery({
    queryKey: [
      'admin-vocabulary-decks',
      scope,
      status,
      appliedQuery,
      page,
      PAGE_SIZE,
    ],
    queryFn: () =>
      getAdminVocabularyDecks({
        scope,
        status: status || undefined,
        q: appliedQuery || undefined,
        page,
        size: PAGE_SIZE,
      }),
  });

  const usageQuery = useQuery({
    queryKey: ['admin-vocabulary-usage', queriedUserId],
    queryFn: () => getAdminVocabularyUserUsage(queriedUserId!),
    enabled: Boolean(queriedUserId),
  });

  const handleSearchSubmit = (e: FormEvent) => {
    e.preventDefault();
    setPage(0);
    setAppliedQuery(searchInput.trim());
  };

  const handleScopeChange = (newScope: AdminModerationScope) => {
    setScope(newScope);
    setPage(0);
  };

  const handleStatusChange = (newStatus: string) => {
    setStatus(newStatus);
    setPage(0);
  };

  const handleUsageSubmit = (e: FormEvent) => {
    e.preventDefault();
    const trimmed = usageInput.trim();
    if (!UUID_REGEX.test(trimmed)) {
      setUsageValidationError(
        'Mã người dùng (userId) phải đúng định dạng UUID (vd: 550e8400-e29b-41d4-a716-446655440000).'
      );
      return;
    }
    setUsageValidationError(null);
    setQueriedUserId(trimmed);
  };

  const decksError = decksQuery.error
    ? formatVocabularyError(decksQuery.error)
    : null;
  const usageError = usageQuery.error
    ? formatVocabularyError(usageQuery.error)
    : null;

  const data = decksQuery.data;
  const items = data?.items ?? [];
  const totalPages = data?.totalPages ?? 0;
  const totalElements = data?.totalElements ?? 0;

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h1 className="text-2xl font-bold text-foreground">
            Kiểm duyệt bộ từ vựng
          </h1>
          <p className="text-sm text-ink-muted">
            Quản lý các bộ từ vựng công khai và bộ từ vựng hệ thống. Bộ riêng tư
            của người dùng không hiển thị tại đây.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          onClick={() => decksQuery.refetch()}
          disabled={decksQuery.isFetching}
          className="gap-1.5 self-start sm:self-auto"
        >
          <RefreshCw
            className={`h-4 w-4 ${decksQuery.isFetching ? 'animate-spin' : ''}`}
          />
          <span>Làm mới</span>
        </Button>
      </div>

      {/* Quota người dùng */}
      <Card className="p-4 space-y-3">
        <div className="flex items-center gap-2">
          <UserCheck className="h-4 w-4 text-primary" />
          <h2 className="text-base font-bold text-foreground">
            Quota người dùng
          </h2>
        </div>
        <form
          onSubmit={handleUsageSubmit}
          className="flex flex-col gap-2 sm:flex-row sm:items-end"
        >
          <div className="flex-1 space-y-1">
            <label
              htmlFor="admin-usage-user-id"
              className="block text-xs font-semibold text-ink-muted"
            >
              Mã người dùng (UUID)
            </label>
            <Input
              id="admin-usage-user-id"
              type="text"
              value={usageInput}
              onChange={(e) => {
                setUsageInput(e.target.value);
                if (usageValidationError) setUsageValidationError(null);
              }}
              placeholder="Nhập UUID người dùng để tra cứu số bộ và số thẻ..."
            />
          </div>
          <Button type="submit" size="sm" disabled={usageQuery.isFetching}>
            Tra cứu quota
          </Button>
        </form>

        {usageValidationError && (
          <p
            role="alert"
            aria-live="polite"
            className="text-xs font-medium text-danger"
          >
            {usageValidationError}
          </p>
        )}

        {usageError && (
          <div
            role="alert"
            aria-live="polite"
            className="rounded-md border border-danger/30 bg-danger/10 p-3 text-xs text-danger flex items-center justify-between gap-2"
          >
            <span>{usageError.message}</span>
            {usageError.isUnauthorized && (
              <Link to="/login" className="underline font-bold">
                Đăng nhập lại
              </Link>
            )}
          </div>
        )}

        {usageQuery.data && !usageError && (
          <div className="rounded-md border border-border bg-background/60 p-3 flex flex-wrap gap-6 text-sm">
            <div>
              <span className="text-ink-muted">Người dùng: </span>
              <span className="font-mono font-semibold text-foreground">
                {usageQuery.data.userId}
              </span>
            </div>
            <div>
              <span className="text-ink-muted">Số bộ đang hoạt động: </span>
              <span className="font-bold text-foreground">
                {usageQuery.data.activeDecks}
              </span>
            </div>
            <div>
              <span className="text-ink-muted">Tổng số thẻ: </span>
              <span className="font-bold text-foreground">
                {usageQuery.data.totalCards}
              </span>
            </div>
          </div>
        )}
      </Card>

      {/* Bộ lọc danh sách */}
      <Card className="p-4">
        <form
          onSubmit={handleSearchSubmit}
          className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4"
        >
          <div className="space-y-1">
            <label
              htmlFor="admin-vocab-scope"
              className="block text-xs font-semibold text-ink-muted"
            >
              Phạm vi
            </label>
            <Select
              id="admin-vocab-scope"
              value={scope}
              onChange={(e) =>
                handleScopeChange(e.target.value as AdminModerationScope)
              }
            >
              <option value="PUBLIC">Công khai (PUBLIC)</option>
              <option value="SYSTEM">Hệ thống (SYSTEM)</option>
            </Select>
          </div>

          <div className="space-y-1">
            <label
              htmlFor="admin-vocab-status"
              className="block text-xs font-semibold text-ink-muted"
            >
              Trạng thái
            </label>
            <Select
              id="admin-vocab-status"
              value={status}
              onChange={(e) => handleStatusChange(e.target.value)}
            >
              <option value="">Tất cả trạng thái</option>
              <option value="ACTIVE">Đang hoạt động (ACTIVE)</option>
              <option value="ARCHIVED">Đã lưu trữ (ARCHIVED)</option>
              <option value="REMOVED">Đã gỡ (REMOVED)</option>
            </Select>
          </div>

          <div className="space-y-1 sm:col-span-2 lg:col-span-2">
            <label
              htmlFor="admin-vocab-search"
              className="block text-xs font-semibold text-ink-muted"
            >
              Tìm kiếm theo tiêu đề / mô tả
            </label>
            <div className="flex gap-2">
              <Input
                id="admin-vocab-search"
                type="text"
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                placeholder="Nhập từ khóa tìm kiếm..."
              />
              <Button type="submit" size="sm" className="gap-1.5 shrink-0">
                <Search className="h-4 w-4" />
                <span>Tìm</span>
              </Button>
            </div>
          </div>
        </form>
      </Card>

      {/* Danh sách bộ từ vựng */}
      {decksQuery.isLoading ? (
        <Card className="p-8 text-center text-sm text-ink-muted">
          Đang tải danh sách bộ từ vựng...
        </Card>
      ) : decksError ? (
        <Card className="p-6 border-danger/30 bg-danger/5">
          <div
            role="alert"
            aria-live="polite"
            className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between"
          >
            <div className="flex items-start gap-2 text-danger">
              <AlertCircle className="h-5 w-5 shrink-0 mt-0.5" />
              <div>
                <p className="font-bold text-sm">
                  Không thể tải danh sách kiểm duyệt
                </p>
                <p className="text-sm">{decksError.message}</p>
              </div>
            </div>
            <div className="flex gap-2">
              {decksError.isUnauthorized && (
                <Link to="/login">
                  <Button size="sm" variant="outline">
                    Đăng nhập lại
                  </Button>
                </Link>
              )}
              <Button
                size="sm"
                variant="outline"
                onClick={() => decksQuery.refetch()}
              >
                Thử lại
              </Button>
            </div>
          </div>
        </Card>
      ) : items.length === 0 ? (
        <Card className="p-8 text-center space-y-2">
          <BookOpen className="h-8 w-8 text-ink-muted mx-auto" />
          <p className="font-semibold text-foreground">
            Không có bộ từ vựng nào phù hợp
          </p>
          <p className="text-sm text-ink-muted">
            Thử thay đổi bộ lọc phạm vi, trạng thái hoặc từ khóa tìm kiếm.
          </p>
        </Card>
      ) : (
        <Card className="overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-border bg-background/60 text-xs font-bold uppercase text-ink-muted">
                <tr>
                  <th className="px-4 py-3">Tiêu đề</th>
                  <th className="px-4 py-3">Loại</th>
                  <th className="px-4 py-3">
                    Chủ sở hữu
                    <span className="block text-[10px] font-normal normal-case">
                      (API chỉ trả mã rút gọn)
                    </span>
                  </th>
                  <th className="px-4 py-3">Trạng thái</th>
                  <th className="px-4 py-3">Hiển thị</th>
                  <th className="px-4 py-3 text-right">Số thẻ</th>
                  <th className="px-4 py-3">Giấy phép</th>
                  <th className="px-4 py-3">Cập nhật</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {items.map((deck) => (
                  <tr
                    key={deck.deckId}
                    className="hover:bg-background/40 transition-colors"
                  >
                    <td className="px-4 py-3 font-semibold text-foreground">
                      <Link
                        to={`/admin/vocabulary/${deck.deckId}`}
                        className="text-primary hover:underline"
                      >
                        {deck.title}
                      </Link>
                    </td>
                    <td className="px-4 py-3 text-xs font-medium">
                      {deck.ownerType === 'SYSTEM' ? 'Hệ thống' : 'Người dùng'}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-ink-muted">
                      {formatShortOwnerId(deck.owner?.ownerId)}
                    </td>
                    <td className="px-4 py-3">
                      <Badge variant={getStatusBadgeVariant(deck.status)}>
                        {deck.status}
                      </Badge>
                    </td>
                    <td className="px-4 py-3 text-xs">{deck.visibility}</td>
                    <td className="px-4 py-3 text-right font-semibold">
                      {deck.cardCount}
                    </td>
                    <td className="px-4 py-3 text-xs text-ink-muted">
                      {deck.license || '—'}
                    </td>
                    <td className="px-4 py-3 text-xs text-ink-muted whitespace-nowrap">
                      {formatDate(deck.updatedAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="flex flex-col gap-2 border-t border-border px-4 py-3 sm:flex-row sm:items-center sm:justify-between text-xs text-ink-muted">
            <span>
              Tổng cộng <strong>{totalElements}</strong> bộ từ vựng — Trang{' '}
              <strong>{page + 1}</strong> / {Math.max(totalPages, 1)}
            </span>
            <div className="flex items-center gap-2">
              <Button
                variant="outline"
                size="sm"
                onClick={() => setPage((p) => Math.max(0, p - 1))}
                disabled={page === 0 || decksQuery.isFetching}
                className="gap-1"
              >
                <ChevronLeft className="h-4 w-4" />
                <span>Trước</span>
              </Button>
              <Button
                variant="outline"
                size="sm"
                onClick={() => setPage((p) => p + 1)}
                disabled={
                  page + 1 >= totalPages || decksQuery.isFetching
                }
                className="gap-1"
              >
                <span>Sau</span>
                <ChevronRight className="h-4 w-4" />
              </Button>
            </div>
          </div>
        </Card>
      )}
    </div>
  );
}
