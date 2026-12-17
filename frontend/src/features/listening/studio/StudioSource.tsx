
import { useEffect, useRef, useState } from 'react';
import * as Tabs from '@radix-ui/react-tabs';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteMedia, getQuota } from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { Input } from '@/components/atoms/Input';
import { Alert } from '@/components/molecules/Alert';
import { QuotaCard } from '@/features/listening/QuotaCard';
import { SourceBadge } from '@/features/listening/SourceBadge';
import { UploadDropzone } from '@/features/listening/UploadDropzone';
import { isAbortError, uploadVideo } from '@/lib/upload';
import type { UploadContentProgress } from '@/lib/upload';
import type { LessonSourceType, LessonSourceView } from '@/types/listening';
import { getStudioError } from './studioErrors';

const quotaKey = ['listening', 'quota'] as const;
const emptyProgress = { loaded: 0, total: 0, percent: 0 };

export function useStudioSource(existing?: LessonSourceView) {
  const queryClient = useQueryClient();
  const [type, setType] = useState<LessonSourceType>(existing?.type ?? 'UPLOAD');
  const [youtubeUrl, setYoutubeUrl] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [mediaId, setMediaId] = useState<string>();
  const [isUploading, setIsUploading] = useState(false);
  const [progress, setProgress] = useState<UploadContentProgress>(emptyProgress);
  const [preflight, setPreflight] = useState(true);
  const [warning, setWarning] = useState<string>();
  const [notFaststart, setNotFaststart] = useState(false);
  const [error, setError] = useState<string>();
  const upload = useRef<AbortController | null>(null);
  const unattached = useRef<string>();
  const mounted = useRef(true);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      upload.current?.abort();
      if (unattached.current) {
        void deleteMedia(unattached.current).catch(() => undefined)
          .finally(() => void queryClient.invalidateQueries({ queryKey: quotaKey }));
      }
    };
  }, [queryClient]);

  function selectFile(next: File | null) {
    if (unattached.current) {
      void deleteMedia(unattached.current).catch(() => undefined)
        .finally(() => void queryClient.invalidateQueries({ queryKey: quotaKey }));
      unattached.current = undefined;
    }
    setFile(next);
    setMediaId(undefined);
    setProgress(emptyProgress);
    setWarning(undefined);
    setNotFaststart(false);
    setError(undefined);
  }

  function reset(sourceType: LessonSourceType) {
    selectFile(null);
    setYoutubeUrl('');
    setType(sourceType);
  }

  async function uploadFile(maxFileBytes?: number) {
    if (!file || upload.current || mediaId) return;
    const controller = new AbortController();
    upload.current = controller;
    setIsUploading(true);
    setError(undefined);
    setWarning(undefined);
    setProgress(emptyProgress);
    try {
      const result = await uploadVideo(file, {
        maxFileBytes,
        signal: controller.signal,
        runPreflight: preflight,
        onReserved: ({ mediaId }) => { unattached.current = mediaId; },
        onProgress: setProgress,
        onPreflight: ({ playable }) => {
          if (!playable) setWarning('Trình duyệt có thể không phát được video này. Bạn vẫn có thể tải lên.');
        },
      });
      if (controller.signal.aborted || !mounted.current) {
        await deleteMedia(result.mediaId).catch(() => undefined);
        return;
      }
      unattached.current = result.mediaId;
      setMediaId(result.mediaId);
      setNotFaststart(result.warnings.includes('NOT_FASTSTART'));
    } catch (cause) {
      const reserved = unattached.current;
      unattached.current = undefined;
      if (reserved && !isAbortError(cause)) await deleteMedia(reserved).catch(() => undefined);
      if (mounted.current) setError(getStudioError(cause));
    } finally {
      upload.current = null;
      if (mounted.current) setIsUploading(false);
      void queryClient.invalidateQueries({ queryKey: quotaKey });
    }
  }

  function markAttached() {
    unattached.current = undefined;
  }

  return {
    type, youtubeUrl, setYoutubeUrl, file, mediaId, isUploading, progress, warning, notFaststart, error,
    preflight, setPreflight, reset, selectFile, uploadFile, markAttached,
    hasChanges: type !== (existing?.type ?? 'UPLOAD') || Boolean(file || youtubeUrl.trim()),
    cancel: () => upload.current?.abort(),
  };
}

const tabClass = 'rounded-sm border border-transparent px-3 py-2 text-sm font-bold focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring data-[state=active]:border-border data-[state=active]:bg-primary data-[state=active]:text-primary-foreground';

export function StudioSource({ source, existing, disabled }: {
  source: ReturnType<typeof useStudioSource>;
  existing?: LessonSourceView;
  disabled: boolean;
}) {
  const quota = useQuery({ queryKey: quotaKey, queryFn: getQuota, enabled: source.type === 'UPLOAD', retry: false });
  const maxBytes = quota.data?.limits.maxFileBytes;
  return (
    <div className="space-y-4">
      {existing && <p className="text-sm">Nguồn hiện tại <SourceBadge sourceType={existing.type} /></p>}
      <Tabs.Root value={source.type} onValueChange={(value) => source.reset(value === 'YOUTUBE' ? 'YOUTUBE' : 'UPLOAD')}>
        <Tabs.List aria-label="Nguồn video" className="mb-4 inline-flex flex-wrap gap-1 rounded-md border border-border bg-muted p-1">
          <Tabs.Trigger className={tabClass} value="UPLOAD" disabled={disabled || source.isUploading}>Tải lên MP4</Tabs.Trigger>
          <Tabs.Trigger className={tabClass} value="YOUTUBE" disabled={disabled || source.isUploading}>Liên kết YouTube</Tabs.Trigger>
        </Tabs.List>
        <Tabs.Content value="UPLOAD" className="space-y-4">
          <QuotaCard quota={quota.data} isLoading={quota.isLoading} isError={quota.isError}
            errorMessage={quota.error ? getStudioError(quota.error) : undefined}
            onRetry={() => void quota.refetch()} />
          <fieldset disabled={disabled} className="space-y-3">
            <UploadDropzone selectedFile={source.file} maxFileBytes={maxBytes} isUploading={source.isUploading}
              progressPercent={source.progress.percent} loadedBytes={source.progress.loaded} totalBytes={source.progress.total}
              uploadError={source.error} preflightWarning={source.warning} uploadedReady={Boolean(source.mediaId)}
              canRetry={Boolean(source.file && !source.mediaId && !source.isUploading)}
              onSelectFile={source.selectFile} onCancelUpload={source.cancel}
              onRetryUpload={() => void source.uploadFile(maxBytes)} />
            {source.notFaststart && <Alert type="info" title="Lưu ý khi tua video">Lần tua đầu tiên có thể mất thêm thời gian tải.</Alert>}
            <label className="flex items-start gap-2 text-sm">
              <input type="checkbox" className="mt-0.5" checked={source.preflight} disabled={source.isUploading}
                onChange={(event) => source.setPreflight(event.target.checked)} />
              Kiểm tra khả năng phát trên trình duyệt trước khi tải lên
            </label>
            <Button type="button" variant="outline" disabled={!source.file || Boolean(source.mediaId) || source.isUploading}
              onClick={() => void source.uploadFile(maxBytes)}>Tải video lên</Button>
          </fieldset>
        </Tabs.Content>
        <Tabs.Content value="YOUTUBE">
          <Input label="Địa chỉ video YouTube" type="url" disabled={disabled} value={source.youtubeUrl}
            placeholder={existing?.type === 'YOUTUBE' ? 'Nhập liên kết mới để thay video' : 'https://www.youtube.com/watch?v=…'}
            onChange={(event) => source.setYoutubeUrl(event.target.value)} />
        </Tabs.Content>
      </Tabs.Root>
    </div>
  );
}
