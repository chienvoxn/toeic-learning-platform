import { Link } from 'react-router-dom';
import { Calendar, CheckCircle2, FileText, Play, Trash2 } from 'lucide-react';
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Progress } from '@/components/atoms/Progress';
import { LessonDetail, ListeningProgress } from '@/types/listening';
import {
  formatBytes,
  formatListeningDate,
  formatTimeMs,
  LEVEL_LABELS,
  TOPIC_LABELS,
} from './format';
import { SourceBadge } from './SourceBadge';

export interface LessonCardProps {
  lesson: LessonDetail;
  progress?: ListeningProgress;
  onRequestDelete: (lesson: LessonDetail) => void;
  isDeleting?: boolean;
}

function computeProgressBarValue(progress?: ListeningProgress): number {
  if (!progress) return 0;
  if (progress.completed) return 100;
  if (progress.maxPositionMs > 0) {
    const ratio = Math.round((progress.lastPositionMs / progress.maxPositionMs) * 100);
    return Math.min(99, Math.max(12, ratio));
  }
  return progress.lastPositionMs > 0 ? 12 : 0;
}

export function LessonCard({
  lesson,
  progress,
  onRequestDelete,
  isDeleting = false,
}: LessonCardProps) {
  const progressValue = computeProgressBarValue(progress);
  const hasProgress = Boolean(
    progress && (progress.completed || progress.lastPositionMs > 0 || progress.maxPositionMs > 0)
  );

  return (
    <Card variant="default" className="flex flex-col justify-between">
      <CardHeader className="pb-3 space-y-2.5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <SourceBadge sourceType={lesson.source.type} />
          <div className="flex flex-wrap items-center gap-1.5">
            {progress?.completed && (
              <Badge variant="success">
                <CheckCircle2 className="mr-1 h-3 w-3" aria-hidden="true" />
                Đã hoàn thành
              </Badge>
            )}
            {lesson.topic && (
              <Badge variant="outline">
                {TOPIC_LABELS[lesson.topic] ?? lesson.topic}
              </Badge>
            )}
            {lesson.level && (
              <Badge variant="outline">
                {LEVEL_LABELS[lesson.level] ?? lesson.level}
              </Badge>
            )}
          </div>
        </div>

        <CardTitle className="line-clamp-2 break-words">
          <Link
            to={`/learner/listening/${lesson.id}`}
            className="hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded-sm"
          >
            {lesson.title}
          </Link>
        </CardTitle>

        {lesson.description && (
          <p className="text-sm text-ink-muted line-clamp-2 leading-relaxed">
            {lesson.description}
          </p>
        )}
      </CardHeader>

      <CardContent className="space-y-3 pb-4">
        <div className="rounded-md border border-border bg-background/60 p-3 space-y-2">
          <div className="flex items-center justify-between text-xs font-bold text-foreground">
            <span>Tiến độ nghe</span>
            <span className="font-mono tabular-nums text-ink-muted">
              {progress?.completed
                ? `Hoàn thành (${formatTimeMs(progress.maxPositionMs)})`
                : hasProgress && progress
                  ? `Dừng ở ${formatTimeMs(progress.lastPositionMs)}`
                  : 'Chưa nghe'}
            </span>
          </div>
          <Progress
            value={progressValue}
            aria-label={`Tiến độ nghe bài ${lesson.title}: ${progressValue}%`}
          />
          {hasProgress && progress && (
            <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-ink-muted font-mono">
              <span>Xa nhất: {formatTimeMs(progress.maxPositionMs)}</span>
              <span>Tốc độ: {progress.playbackRate}x</span>
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
          <span className="inline-flex items-center gap-1">
            <Calendar className="h-3.5 w-3.5" aria-hidden="true" />
            Cập nhật: {formatListeningDate(lesson.updatedAt)}
          </span>
          <span className="inline-flex items-center gap-2">
            {lesson.transcript.available && (
              <span className="inline-flex items-center gap-1 font-medium text-foreground">
                <FileText className="h-3.5 w-3.5" aria-hidden="true" />
                {lesson.transcript.segmentCount} đoạn
              </span>
            )}
            {lesson.source.type === 'UPLOAD' && lesson.source.media?.sizeBytes != null && (
              <span className="font-mono">{formatBytes(lesson.source.media.sizeBytes)}</span>
            )}
          </span>
        </div>
      </CardContent>

      <CardFooter className="pt-0 flex items-center justify-between gap-2">
        <Link
          to={`/learner/listening/${lesson.id}`}
          className="inline-flex flex-1 items-center justify-center gap-2 h-9 px-3 rounded-md border-2 border-border bg-primary text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          <Play className="h-4 w-4" aria-hidden="true" />
          {hasProgress && !progress?.completed ? 'Nghe tiếp' : 'Phát bài'}
        </Link>

        <Button
          type="button"
          variant="outline"
          size="sm"
          className="h-9 px-3"
          disabled={isDeleting}
          onClick={() => onRequestDelete(lesson)}
          aria-label={`Xóa bài nghe ${lesson.title}`}
        >
          <Trash2 className="h-4 w-4" aria-hidden="true" />
          Xóa
        </Button>
      </CardFooter>
    </Card>
  );
}
