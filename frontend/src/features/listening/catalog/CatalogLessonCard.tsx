import { Link } from 'react-router-dom';
import { FileText, Headphones, ListChecks } from 'lucide-react';
import { Badge } from '@/components/atoms/Badge';
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from '@/components/atoms/Card';
import { SourceBadge } from '@/features/listening/SourceBadge';
import { LEVEL_LABELS, TOPIC_LABELS } from '@/features/listening/format';
import type { CatalogEntry, LessonDetail } from '@/types/listening';

export const catalogActionLinkClass = 'inline-flex min-h-10 items-center justify-center gap-2 rounded-md border-2 border-border bg-primary px-4 py-2 text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';

export function CatalogLessonBadges({ source, topic, level }: Pick<LessonDetail, 'source' | 'topic' | 'level'>) {
  return (
    <div className="flex flex-wrap items-center gap-2">
      {source.type === 'YOUTUBE' ? <SourceBadge sourceType={source.type} /> : <Badge>Video MP4</Badge>}
      {topic && <Badge variant="outline">{TOPIC_LABELS[topic] ?? topic}</Badge>}
      {level && <Badge variant="outline">{LEVEL_LABELS[level] ?? level}</Badge>}
    </div>
  );
}

export function CatalogLessonCard({
  lesson,
  lessonPathPrefix = '/listening',
}: {
  lesson: CatalogEntry;
  lessonPathPrefix?: string;
}) {
  return (
    <Card className="flex flex-col">
      <CardHeader className="space-y-3 pb-3">
        <CatalogLessonBadges {...lesson} />
        <CardTitle className="break-words">{lesson.title}</CardTitle>
      </CardHeader>
      <CardContent className="flex-1 space-y-3">
        {lesson.description && <p className="line-clamp-2 break-words text-sm text-ink-muted">{lesson.description}</p>}
        <div className="flex flex-wrap gap-x-3 gap-y-1 text-xs font-medium text-ink-muted">
          {lesson.hasTranscript && <span className="inline-flex items-center gap-1"><FileText className="h-4 w-4" aria-hidden="true" /> Có bản chép lời</span>}
          {lesson.hasLinkedQuiz && <span className="inline-flex items-center gap-1"><ListChecks className="h-4 w-4" aria-hidden="true" /> Có bài thi liên kết</span>}
        </div>
      </CardContent>
      <CardFooter className="flex-wrap gap-2">
        <Link to={`${lessonPathPrefix}/${encodeURIComponent(lesson.id)}`} className={catalogActionLinkClass} aria-label={`Xem bài nghe ${lesson.title}`}>
          <Headphones className="h-4 w-4" aria-hidden="true" /> Xem bài nghe
        </Link>
        {lesson.hasExercises === true && (
          <Link
            to={`/learner/listening/exercises/${encodeURIComponent(lesson.id)}`}
            className={catalogActionLinkClass}
            aria-label={`Làm bài tập ${lesson.title}`}
          >
            <ListChecks className="h-4 w-4" aria-hidden="true" /> Làm bài tập
          </Link>
        )}
      </CardFooter>
    </Card>
  );
}
