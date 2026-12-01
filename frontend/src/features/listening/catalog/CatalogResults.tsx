import type { ReactNode } from 'react';
import { Headphones } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { QuizCardSkeleton } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { EmptyState } from '@/components/molecules/EmptyState';
import { Pagination } from '@/components/molecules/Pagination';
import { getListeningErrorMessage, mapListeningErrorCode } from '@/features/listening/errors';
import { extractListeningErrorPayload } from '@/api/listening';
import type { PageResult } from '@/types/listening';

export const listeningCatalogKey = ['listening', 'catalog'] as const;

export function getCatalogErrorMessage(error: unknown): string {
  const payload = extractListeningErrorPayload(error);
  switch (payload?.code) {
    case 'INVALID_STATE':
      return 'Trạng thái hiện tại của bài nghe không cho phép thao tác này.';
    case 'LINKED_QUIZ_INVALID':
      return 'Bài thi liên kết không còn hợp lệ. Hãy kiểm tra liên kết trước khi thử lại.';
    case 'SOURCE_LOCKED':
      return 'Nguồn của bài nghe đã được khóa.';
    default:
      return payload?.code ? mapListeningErrorCode(payload.code, payload.details) : getListeningErrorMessage(error);
  }
}

interface Props {
  data?: PageResult<unknown>;
  isLoading: boolean;
  isError: boolean;
  error: unknown;
  refetch: () => void;
  onPageChange: (page: number) => void;
  emptyTitle: string;
  emptyDescription: string;
  children: ReactNode;
}

export function CatalogResults({
  data, isLoading, isError, error, refetch, onPageChange, emptyTitle, emptyDescription, children,
}: Props) {
  if (isLoading) {
    return <div role="status" aria-label="Đang tải bài nghe"><QuizCardSkeleton /></div>;
  }
  if (isError) {
    return (
      <Alert type="error" title="Không thể tải danh sách bài nghe">
        <p>{getCatalogErrorMessage(error)}</p>
        <Button className="mt-2" variant="outline" size="sm" onClick={refetch}>Thử lại</Button>
      </Alert>
    );
  }
  if (!data) return null;
  if (!data.items.length) {
    return (
      <EmptyState icon={Headphones} title={emptyTitle} description={emptyDescription}
        actionText={data.page > 0 ? 'Về trang đầu' : undefined}
        onAction={data.page > 0 ? () => onPageChange(0) : undefined} />
    );
  }
  return (
    <div className="space-y-4">
      {children}
      <Pagination currentPage={data.page} totalPages={Math.ceil(data.total / data.size)}
        totalItems={data.total} pageSize={data.size} onPageChange={onPageChange}
        className="rounded-md border border-border" />
    </div>
  );
}
