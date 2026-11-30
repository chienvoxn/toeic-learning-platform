import { Film, Youtube } from 'lucide-react';
import { Badge } from '@/components/atoms/Badge';
import { LessonSourceType } from '@/types/listening';

export interface SourceBadgeProps {
  sourceType: LessonSourceType;
  className?: string;
}

export function SourceBadge({ sourceType, className }: SourceBadgeProps) {
  if (sourceType === 'YOUTUBE') {
    return (
      <Badge variant="secondary" className={className}>
        <Youtube className="mr-1 h-3.5 w-3.5" aria-hidden="true" />
        YouTube
      </Badge>
    );
  }

  return (
    <Badge variant="default" className={className}>
      <Film className="mr-1 h-3.5 w-3.5" aria-hidden="true" />
      MP4 cá nhân
    </Badge>
  );
}
