import React, { useMemo, useRef, useState } from 'react';
import { FileUp, RefreshCw, Save, X } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { Alert } from '@/components/molecules/Alert';
import { TranscriptSegment } from '@/types/listening';
import { getListeningErrorMessage } from './errors';
import { extractListeningErrorPayload } from '@/api/listening';
import { formatTimeMs } from './format';
import {
  MAX_SUBTITLE_INPUT_BYTES,
  parseSubtitleTranscript,
} from './srt';

export interface TranscriptEditorProps {
  initialSegments: TranscriptSegment[];
  version: number;
  isSaving: boolean;
  onSave: (segments: TranscriptSegment[], version: number) => Promise<void>;
  onReloadLatest: () => Promise<number>;
  onCancel: () => void;
}

function formatSrtTimestamp(ms: number): string {
  const safe = Math.max(0, Math.round(ms));
  const hours = Math.floor(safe / 3_600_000);
  const minutes = Math.floor((safe % 3_600_000) / 60_000);
  const seconds = Math.floor((safe % 60_000) / 1000);
  const millis = safe % 1000;
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')},${String(millis).padStart(3, '0')}`;
}

function segmentsToSrtText(segments: readonly TranscriptSegment[]): string {
  return segments
    .map(
      (seg, idx) =>
        `${idx + 1}\n${formatSrtTimestamp(seg.startMs)} --> ${formatSrtTimestamp(seg.endMs)}\n${seg.text}`
    )
    .join('\n\n');
}

export function TranscriptEditor({
  initialSegments,
  version,
  isSaving,
  onSave,
  onReloadLatest,
  onCancel,
}: TranscriptEditorProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [rawText, setRawText] = useState<string>(() =>
    initialSegments.length > 0 ? segmentsToSrtText(initialSegments) : ''
  );
  const [fileError, setFileError] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [isStaleVersion, setIsStaleVersion] = useState(false);
  const [isReloading, setIsReloading] = useState(false);
  const [reloadedVersion, setReloadedVersion] = useState<number | null>(null);

  const parsed = useMemo(() => {
    if (!rawText.trim()) {
      return {
        format: 'SRT' as const,
        segments: [] as TranscriptSegment[],
        errors: [],
        valid: true,
      };
    }
    return parseSubtitleTranscript(rawText);
  }, [rawText]);

  const handleImportFile = async (event: React.ChangeEvent<HTMLInputElement>) => {
    setFileError(null);
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    if (file.size > MAX_SUBTITLE_INPUT_BYTES) {
      setFileError('Tệp phụ đề vượt quá giới hạn tối đa 200 KB.');
      return;
    }

    const content = await file.text();
    setRawText(content);
  };

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (isSaving || isReloading || isStaleVersion || !parsed.valid) {
      return;
    }
    setSubmitError(null);

    try {
      await onSave(parsed.segments, reloadedVersion ?? version);
    } catch (error) {
      const payload = extractListeningErrorPayload(error);
      if (payload?.code === 'STALE_VERSION' || payload?.status === 409) {
        setIsStaleVersion(true);
      }
      setSubmitError(getListeningErrorMessage(error));
    }
  };

  const handleReloadLatest = async () => {
    setIsReloading(true);
    try {
      const latestVersion = await onReloadLatest();
      setReloadedVersion(latestVersion);
      setIsStaleVersion(false);
      setSubmitError(null);
    } catch (error) {
      setSubmitError(getListeningErrorMessage(error));
    } finally {
      setIsReloading(false);
    }
  };

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="space-y-0.5">
          <h4 className="text-sm font-extrabold text-foreground">
            Chỉnh sửa transcript (SRT / WebVTT)
          </h4>
          <p className="text-xs text-ink-muted">
            Nhập tệp .srt/.vtt (tối đa 200 KB) hoặc dán trực tiếp nội dung phụ đề bên dưới. Để trống để xóa transcript.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <input
            ref={fileInputRef}
            type="file"
            accept=".srt,.vtt,text/vtt,text/plain"
            className="sr-only"
            aria-label="Chọn tệp SRT hoặc VTT"
            onChange={(e) => void handleImportFile(e)}
          />
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => fileInputRef.current?.click()}
            disabled={isSaving}
          >
            <FileUp className="h-3.5 w-3.5" aria-hidden="true" />
            Nhập tệp SRT/VTT
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={onCancel}
            disabled={isSaving}
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
            Đóng
          </Button>
        </div>
      </div>

      {fileError && (
        <Alert type="error" title="Không thể đọc tệp phụ đề">
          {fileError}
        </Alert>
      )}

      <div className="space-y-1.5">
        <label htmlFor="transcript-raw-input" className="block text-sm font-bold text-foreground">
          Nội dung SRT / VTT
        </label>
        <textarea
          id="transcript-raw-input"
          rows={8}
          value={rawText}
          onChange={(e) => setRawText(e.target.value)}
          disabled={isSaving}
          placeholder={'1\n00:00:01,000 --> 00:00:04,500\nWelcome to the TOEIC listening studio.'}
          className="w-full rounded-md border-[1.5px] border-border bg-surface px-3 py-2 font-mono text-xs text-foreground placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        />
      </div>

      {!parsed.valid && parsed.errors.length > 0 && (
        <Alert type="error" title="Phụ đề có lỗi cú pháp">
          <ul className="list-disc pl-5 space-y-1 text-xs">
            {parsed.errors.slice(0, 10).map((err, idx) => (
              <li key={`${err.line}-${err.code}-${idx}`}>{err.message}</li>
            ))}
          </ul>
          {parsed.errors.length > 10 && (
            <p className="mt-1 text-xs font-bold">
              ...và {parsed.errors.length - 10} lỗi khác.
            </p>
          )}
        </Alert>
      )}

      {parsed.valid && parsed.segments.length > 0 && (
        <div className="rounded-md border border-border bg-background/60 p-3 space-y-2">
          <p className="text-xs font-bold text-foreground">
            Xem trước ({parsed.format} · {parsed.segments.length} đoạn)
          </p>
          <div className="max-h-40 overflow-y-auto space-y-1.5 pr-1">
            {parsed.segments.slice(0, 20).map((seg, idx) => (
              <div
                key={`${seg.startMs}-${idx}`}
                className="flex items-start gap-2 text-xs text-foreground"
              >
                <span className="font-mono font-bold text-ink-muted shrink-0">
                  {formatTimeMs(seg.startMs)}–{formatTimeMs(seg.endMs)}
                </span>
                <span className="break-words">{seg.text}</span>
              </div>
            ))}
            {parsed.segments.length > 20 && (
              <p className="text-[11px] text-ink-muted font-medium">
                Đang hiển thị 20 / {parsed.segments.length} đoạn đầu tiên...
              </p>
            )}
          </div>
        </div>
      )}

      {submitError && (
        <Alert type="error" title="Không thể lưu transcript">
          <div className="space-y-2.5">
            <p>{submitError}</p>
            {isStaleVersion && (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => void handleReloadLatest()}
                disabled={isReloading}
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Tải lại phiên bản mới nhất
              </Button>
            )}
          </div>
        </Alert>
      )}

      <div className="flex justify-end gap-2">
        <Button
          type="button"
          variant="outline"
          size="sm"
          onClick={onCancel}
          disabled={isSaving}
        >
          Hủy
        </Button>
        <Button
          type="submit"
          variant="primary"
          size="sm"
          isLoading={isSaving}
          disabled={isSaving || isReloading || isStaleVersion || !parsed.valid}
        >
          <Save className="h-3.5 w-3.5" aria-hidden="true" />
          Lưu transcript
        </Button>
      </div>
    </form>
  );
}
