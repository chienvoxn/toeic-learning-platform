
import { useEffect, useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { PlayerShell } from '@/features/listening/PlayerShell';
import { TranscriptPanel } from '@/features/listening/TranscriptPanel';
import { YoutubeFooter } from '@/features/listening/YoutubeFooter';
import type { PlayerAdapter } from '@/features/listening/player/PlayerAdapter';
import type { CatalogLessonDetail, TranscriptSegment } from '@/types/listening';

export function StudioPreview({ lesson, segments, onClose }: {
  lesson: CatalogLessonDetail;
  segments: TranscriptSegment[];
  onClose: () => void;
}) {
  const [adapter, setAdapter] = useState<PlayerAdapter | null>(null);
  const [time, setTime] = useState(0);

  useEffect(() => adapter?.onTimeUpdate((seconds) => setTime(seconds)), [adapter]);

  return (
    <Card variant="elevated">
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-2">
        <CardTitle>Xem trước như học viên</CardTitle>
        <Button type="button" variant="outline" onClick={onClose}>Đóng xem trước</Button>
      </CardHeader>
      <CardContent className="space-y-4">
        <h3 className="text-lg font-extrabold">{lesson.title}</h3>
        {lesson.description && <p className="whitespace-pre-wrap break-words">{lesson.description}</p>}
        {/* PlayerShell starts and clears its own playback session on mount and unmount. */}
        <PlayerShell lesson={{ ...lesson, linkedQuiz: null }} onAdapterReady={setAdapter} />
        {lesson.source.type === 'YOUTUBE' && <YoutubeFooter />}
        <TranscriptPanel segments={segments} currentTimeSec={time} isLoading={false} isError={false}
          onSeek={(seconds) => adapter?.seek(seconds)} isOwner={false} />
      </CardContent>
    </Card>
  );
}
