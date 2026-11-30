import { HardDrive, Video } from 'lucide-react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Progress } from '@/components/atoms/Progress';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { MediaQuota } from '@/types/listening';
import { formatBytes } from './format';

export interface QuotaCardProps {
  quota?: MediaQuota;
  isLoading: boolean;
  isError: boolean;
  errorMessage?: string;
  onRetry?: () => void;
}

export function QuotaCard({
  quota,
  isLoading,
  isError,
  errorMessage,
  onRetry,
}: QuotaCardProps) {
  if (isLoading) {
    return (
      <Card variant="default" aria-label="Đang tải hạn mức lưu trữ">
        <CardHeader className="pb-3">
          <SkeletonLoader className="h-5 w-48" />
        </CardHeader>
        <CardContent className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <SkeletonLoader className="h-16 w-full" />
          <SkeletonLoader className="h-16 w-full" />
        </CardContent>
      </Card>
    );
  }

  if (isError || !quota) {
    return (
      <Alert type="warning" title="Không tải được thông tin hạn mức">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span>{errorMessage ?? 'Vui lòng thử tải lại thông tin hạn mức lưu trữ.'}</span>
          {onRetry && (
            <button
              type="button"
              onClick={onRetry}
              className="rounded-sm border border-border bg-surface px-2.5 py-1 text-xs font-bold text-foreground hover:bg-muted"
            >
              Thử lại
            </button>
          )}
        </div>
      </Alert>
    );
  }

  const videoPercent =
    quota.limits.maxVideos > 0
      ? Math.min(100, Math.round((quota.usage.videoCount / quota.limits.maxVideos) * 100))
      : 0;
  const bytesPercent =
    quota.limits.maxTotalBytes > 0
      ? Math.min(100, Math.round((quota.usage.usedBytes / quota.limits.maxTotalBytes) * 100))
      : 0;

  return (
    <Card variant="default" aria-label="Hạn mức lưu trữ video cá nhân">
      <CardHeader className="pb-3 flex flex-row flex-wrap items-center justify-between gap-2">
        <div className="space-y-0.5">
          <CardTitle className="text-base">Hạn mức video MP4 cá nhân</CardTitle>
          <p className="text-xs text-ink-muted">
            Tối đa {formatBytes(quota.limits.maxFileBytes)} mỗi tệp. Video YouTube không tính dung lượng lưu trữ.
          </p>
        </div>
        <Badge variant={quota.tier === 'TEACHER' ? 'pro' : 'outline'}>
          Hạng {quota.tier}
        </Badge>
      </CardHeader>
      <CardContent className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <div className="rounded-md border border-border bg-background/60 p-3.5 space-y-2">
          <div className="flex items-center justify-between text-xs font-bold text-foreground">
            <span className="inline-flex items-center gap-1.5">
              <Video className="h-4 w-4" aria-hidden="true" />
              Số video đã dùng
            </span>
            <span className="font-mono tabular-nums">
              {quota.usage.videoCount} / {quota.limits.maxVideos} video
            </span>
          </div>
          <Progress
            value={videoPercent}
            aria-label={`Số video đã dùng ${quota.usage.videoCount} trên ${quota.limits.maxVideos}`}
          />
        </div>

        <div className="rounded-md border border-border bg-background/60 p-3.5 space-y-2">
          <div className="flex items-center justify-between text-xs font-bold text-foreground">
            <span className="inline-flex items-center gap-1.5">
              <HardDrive className="h-4 w-4" aria-hidden="true" />
              Dung lượng đã dùng
            </span>
            <span className="font-mono tabular-nums">
              {formatBytes(quota.usage.usedBytes)} / {formatBytes(quota.limits.maxTotalBytes)}
            </span>
          </div>
          <Progress
            value={bytesPercent}
            aria-label={`Dung lượng đã dùng ${formatBytes(quota.usage.usedBytes)} trên ${formatBytes(quota.limits.maxTotalBytes)}`}
          />
        </div>
      </CardContent>
    </Card>
  );
}
