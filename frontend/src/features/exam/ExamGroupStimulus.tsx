import { useId, useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { useProtectedMediaUrl } from '@/hooks/useProtectedMediaUrl';
import { evictProtectedMediaEntry } from '@/lib/protected-media';
import type { ExamGroup } from '@/types/attempt';
import { ExamAudioBar } from './ExamAudioBar';

function GroupImage({ path, alt, userKey }: { path: string; alt: string; userKey: string | null }) {
  const [decodeError, setDecodeError] = useState(false);
  const media = useProtectedMediaUrl(path, { userKey });
  if (media.status === 'error' || decodeError) {
    return (
      <div>
        <p role="alert">Không tải được hình ảnh.</p>
        <Button type="button" variant="outline" onClick={() => {
          evictProtectedMediaEntry(userKey, path);
          setDecodeError(false);
          media.retry();
        }}>Tải lại ảnh</Button>
      </div>
    );
  }
  if (!media.url) return <p role="status">Đang tải hình ảnh…</p>;
  return <img src={media.url} alt={alt} className="mx-auto max-h-[45vh] w-full object-contain"
    onError={() => setDecodeError(true)} />;
}

export function ExamGroupStimulus({ attemptId, group, userKey }: {
  attemptId: string;
  group: ExamGroup;
  userKey: string | null;
}) {
  const [expanded, setExpanded] = useState(true);
  const documentsId = useId();
  const prefix = `/ms/v1/attempts/${encodeURIComponent(attemptId)}/groups/${encodeURIComponent(group.id)}/media`;
  const ordered = [...group.documents].sort((a, b) => a.position - b.position);
  const passage = ordered.filter((doc) => doc.body && !['audio', 'image', 'transcript'].includes(doc.kind.toLowerCase()));
  const media = ordered.filter((doc) => doc.mediaId && ['audio', 'image'].includes(doc.kind.toLowerCase()));
  if (!passage.length && !media.length) return null;
  return (
    <Card className="min-w-0 space-y-2 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="font-extrabold">Tài liệu nhóm câu hỏi</h2>
        <Button type="button" size="sm" variant="outline" className="lg:hidden"
          aria-expanded={expanded} aria-controls={documentsId} onClick={() => setExpanded(!expanded)}>
          {expanded ? 'Thu gọn tài liệu' : 'Mở tài liệu'}
        </Button>
      </div>
      <div id={documentsId} className={`${expanded ? 'block' : 'hidden'} lg:block space-y-2`}>
        {media.map((doc) => {
          const path = `${prefix}/${encodeURIComponent(doc.mediaId ?? '')}`;
          return doc.kind.toLowerCase() === 'image'
            ? <GroupImage key={doc.id} path={path} alt={doc.altText || 'Ảnh của đề bài'} userKey={userKey} />
            : <ExamAudioBar key={doc.id} path={path} userKey={userKey} />;
        })}
        {!!passage.length && (
          <div tabIndex={0} role="region" aria-label="Văn bản của nhóm câu hỏi" data-shortcut-ignore="true"
            className="space-y-3 lg:max-h-[55vh] lg:overflow-y-auto">
            {passage.map((doc) => (
              <div key={doc.id} className={`whitespace-pre-wrap break-words text-sm${['table', 'schedule', 'chart-as-text'].includes(doc.kind.toLowerCase()) ? ' font-mono' : ''}`}>
                {doc.body}
              </div>
            ))}
          </div>
        )}
      </div>
    </Card>
  );
}
