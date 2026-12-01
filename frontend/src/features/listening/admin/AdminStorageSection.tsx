import { useQuery } from '@tanstack/react-query';
import { adminGetStorage } from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { formatBytes } from './formatters';

export function AdminStorageSection() {
  const storageQuery = useQuery({
    queryKey: ['admin-listening-storage'],
    queryFn: adminGetStorage,
  });

  if (storageQuery.isLoading) {
    return (
      <div className="rounded-md border border-border bg-surface p-8 text-center text-sm text-ink-muted">
        Đang tải thông tin dung lượng lưu trữ...
      </div>
    );
  }

  if (storageQuery.isError) {
    return (
      <div
        role="alert"
        className="flex flex-col items-center gap-3 rounded-md border border-destructive bg-destructive/10 p-6 text-center"
      >
        <p className="text-sm font-semibold text-destructive">
          {getListeningErrorMessage(storageQuery.error)}
        </p>
        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={() => void storageQuery.refetch()}
        >
          Làm mới
        </Button>
      </div>
    );
  }

  const data = storageQuery.data;
  const usedBytes = data?.usedBytes ?? 0;
  const capBytes = data?.capBytes ?? 0;
  const diskFreeBytes = data?.diskFreeBytes ?? 0;
  const percent =
    capBytes > 0 ? Math.min(100, Math.round((usedBytes / capBytes) * 100)) : 0;

  return (
    <section
      aria-label="Dung lượng lưu trữ toàn cục"
      className="space-y-4 rounded-md border-2 border-border bg-surface p-6"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-extrabold text-foreground">
          Dung lượng lưu trữ bài nghe
        </h3>
        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={() => void storageQuery.refetch()}
        >
          Làm mới
        </Button>
      </div>

      <div className="space-y-2">
        <div className="flex items-center justify-between text-sm">
          <span className="text-ink-muted">Mức sử dụng hiện tại</span>
          <span className="font-bold text-foreground">{percent}%</span>
        </div>
        <div
          role="progressbar"
          aria-valuenow={percent}
          aria-valuemin={0}
          aria-valuemax={100}
          className="h-3 w-full overflow-hidden rounded-full border border-border bg-background"
        >
          <div
            className="h-full bg-primary transition-all"
            style={{ width: `${percent}%` }}
          />
        </div>
      </div>

      <div className="grid grid-cols-1 gap-4 pt-2 sm:grid-cols-3">
        <div className="rounded-sm border border-border bg-background p-3">
          <p className="text-xs font-bold text-ink-muted">Đã sử dụng</p>
          <p className="mt-1 text-lg font-extrabold text-foreground">
            {formatBytes(usedBytes)}
          </p>
        </div>
        <div className="rounded-sm border border-border bg-background p-3">
          <p className="text-xs font-bold text-ink-muted">Giới hạn toàn cục</p>
          <p className="mt-1 text-lg font-extrabold text-foreground">
            {formatBytes(capBytes)}
          </p>
        </div>
        <div className="rounded-sm border border-border bg-background p-3">
          <p className="text-xs font-bold text-ink-muted">Dung lượng đĩa trống</p>
          <p className="mt-1 text-lg font-extrabold text-foreground">
            {formatBytes(diskFreeBytes)}
          </p>
        </div>
      </div>
    </section>
  );
}
