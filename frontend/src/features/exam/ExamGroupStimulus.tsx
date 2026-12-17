import { useEffect, useId, useRef, useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { useProtectedMediaUrl } from '@/hooks/useProtectedMediaUrl';
import { evictProtectedMediaEntry } from '@/lib/protected-media';
import type { ExamGroup } from '@/types/attempt';

function GroupMedia({ path, audio, alt, userKey }: {
  path: string;
  audio: boolean;
  alt: string;
  userKey: string | null;
}) {
  const [requested, setRequested] = useState(!audio);
  const [decodeError, setDecodeError] = useState(false);
  const player = useRef<HTMLAudioElement>(null);
  const media = useProtectedMediaUrl(requested ? path : null, { userKey });

  useEffect(() => {
    const element = player.current;
    if (!media.url || !element) return;
    if (document.visibilityState !== 'hidden') void element.play()?.catch(() => {
      // Native controls remain available if the browser requires another gesture.
    });
    const pauseWhenHidden = () => {
      if (document.visibilityState === 'hidden') element.pause();
    };
    document.addEventListener('visibilitychange', pauseWhenHidden);
    return () => {
      document.removeEventListener('visibilitychange', pauseWhenHidden);
      element.pause();
    };
  }, [media.url]);

  if (!requested) return <Button type="button" onClick={() => setRequested(true)}>Phát audio</Button>;
  if (media.status === 'error' || decodeError) {
    return (
      <div>
        <p role="alert">Không tải được {audio ? 'âm thanh' : 'hình ảnh'}.</p>
        <Button type="button" variant="outline" onClick={() => {
          evictProtectedMediaEntry(userKey, path);
          setDecodeError(false);
          media.retry();
        }}>Tải lại {audio ? 'audio' : 'ảnh'}</Button>
      </div>
    );
  }
  if (!media.url) return <p role="status">Đang tải {audio ? 'âm thanh' : 'hình ảnh'}…</p>;
  return audio
    ? <audio ref={player} controls preload="none" src={media.url} aria-label={alt}
        className="w-full max-w-full" onError={() => setDecodeError(true)} />
    : <img src={media.url} alt={alt} className="max-w-full h-auto" onError={() => setDecodeError(true)} />;
}

export function ExamGroupStimulus({ attemptId, group, userKey }: {
  attemptId: string;
  group: ExamGroup;
  userKey: string | null;
}) {
  const [expanded, setExpanded] = useState(true);
  const documentsId = useId();
  if (!group.documents.length) return null;
  const prefix = `/ms/v1/attempts/${encodeURIComponent(attemptId)}/groups/${encodeURIComponent(group.id)}/media`;
  return (
    <Card className="min-w-0 p-3 sm:p-4 space-y-3 lg:max-h-[65vh] lg:overflow-y-auto">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-extrabold">Tài liệu nhóm câu hỏi</h2>
        <Button type="button" size="sm" variant="outline" className="lg:hidden"
          aria-expanded={expanded} aria-controls={documentsId} onClick={() => setExpanded(!expanded)}>
          {expanded ? 'Thu gọn tài liệu' : 'Mở tài liệu'}
        </Button>
      </div>
      <div id={documentsId} className={`${expanded ? 'block' : 'hidden'} lg:block space-y-3`}>
        {[...group.documents].sort((a, b) => a.position - b.position).map((doc) => {
          const kind = doc.kind.toLowerCase();
          if (kind === 'audio' || kind === 'image') {
            return doc.mediaId && <GroupMedia key={doc.id}
              path={`${prefix}/${encodeURIComponent(doc.mediaId)}`}
              audio={kind === 'audio'} alt={doc.altText || (kind === 'audio' ? 'Audio nhóm câu hỏi' : 'Ảnh của đề bài')}
              userKey={userKey} />;
          }
          if (!doc.body || kind === 'transcript') return null;
          const tabular = ['table', 'schedule', 'chart-as-text'].includes(kind);
          return (
            <div key={doc.id} className={`whitespace-pre-wrap break-words text-sm${tabular ? ' font-mono' : ''}`}>
              {doc.body}
            </div>
          );
        })}
      </div>
    </Card>
  );
}
