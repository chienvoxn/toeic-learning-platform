import { Edit3, FileText, RefreshCw } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { EmptyState } from '@/components/molecules/EmptyState';
import { cn } from '@/lib/utils';
import { TranscriptSegment } from '@/types/listening';
import { formatTimeMs } from './format';

export interface TranscriptPanelProps {
  segments: TranscriptSegment[];
  currentTimeSec: number;
  isLoading: boolean;
  isError: boolean;
  errorMessage?: string;
  onRetry?: () => void;
  onSeek: (seconds: number) => void;
  isOwner: boolean;
  onOpenEditor?: () => void;
}

export function findActiveSegmentIndex(
  segments: readonly TranscriptSegment[],
  currentTimeSec: number
): number {
  if (segments.length === 0) return -1;
  const currentMs = Math.max(0, Math.round(currentTimeSec * 1000));
  for (let i = 0; i < segments.length; i += 1) {
    const seg = segments[i];
    if (currentMs >= seg.startMs && currentMs < seg.endMs) {
      return i;
    }
  }
  const last = segments[segments.length - 1];
  if (last && currentMs === last.endMs) {
    return segments.length - 1;
  }
  return -1;
}

export function TranscriptPanel({
  segments,
  currentTimeSec,
  isLoading,
  isError,
  errorMessage,
  onRetry,
  onSeek,
  isOwner,
  onOpenEditor,
}: TranscriptPanelProps) {
  const activeIndex = findActiveSegmentIndex(segments, currentTimeSec);

  if (isLoading) {
    return (
      <div className="space-y-3" aria-label="Đang tải transcript">
        <SkeletonLoader className="h-12 w-full" />
        <SkeletonLoader className="h-12 w-full" />
        <SkeletonLoader className="h-12 w-full" />
      </div>
    );
  }

  if (isError) {
    return (
      <Alert type="error" title="Không thể tải transcript">
        <div className="space-y-3">
          <p>{errorMessage ?? 'Đã xảy ra lỗi khi tải nội dung transcript.'}</p>
          {onRetry && (
            <Button type="button" variant="outline" size="sm" onClick={onRetry}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Thử lại
            </Button>
          )}
        </div>
      </Alert>
    );
  }

  if (segments.length === 0) {
    return (
      <EmptyState
        icon={FileText}
        title="Chưa có transcript cho bài nghe này"
        description={
          isOwner
            ? 'Bạn có thể nhập từ tệp phụ đề .srt / .vtt hoặc dán văn bản để đồng bộ theo thời gian phát.'
            : 'Bài nghe này hiện chưa có phụ đề.'
        }
        actionText={isOwner && onOpenEditor ? 'Thêm transcript' : undefined}
        onAction={isOwner ? onOpenEditor : undefined}
      />
    );
  }

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs text-ink-muted">
          Bấm vào một câu hoặc nhấn Enter / Space để tua tới đoạn tương ứng.
        </p>
        {isOwner && onOpenEditor && (
          <Button type="button" variant="outline" size="sm" onClick={onOpenEditor}>
            <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />
            Sửa transcript
          </Button>
        )}
      </div>

      <div
        className="max-h-96 overflow-y-auto space-y-2 pr-1"
        role="list"
        aria-label="Danh sách đoạn transcript"
      >
        {segments.map((segment, index) => {
          const isActive = index === activeIndex;
          return (
            <div key={`${segment.startMs}-${segment.endMs}-${index}`} role="listitem">
              <button
                type="button"
                onClick={() => onSeek(segment.startMs / 1000)}
                aria-current={isActive ? 'true' : undefined}
                aria-label={`Tua tới ${formatTimeMs(segment.startMs)}: ${segment.text}`}
                className={cn(
                  'w-full text-left rounded-md border px-3.5 py-2.5 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                  isActive
                    ? 'border-2 border-border bg-primary-light shadow-subtle'
                    : 'border-border/50 bg-surface hover:bg-muted'
                )}
              >
                <div className="flex items-start gap-3">
                  <span className="shrink-0 rounded-sm border border-border bg-background px-1.5 py-0.5 font-mono text-xs font-bold text-foreground tabular-nums">
                    {formatTimeMs(segment.startMs)}
                  </span>
                  <span className="text-sm text-foreground leading-relaxed break-words">
                    {segment.text}
                  </span>
                </div>
              </button>
            </div>
          );
        })}
      </div>
    </div>
  );
}
