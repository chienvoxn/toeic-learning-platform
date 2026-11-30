import React, { useRef, useState } from 'react';
import { FileVideo, RefreshCw, UploadCloud, X } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { Progress } from '@/components/atoms/Progress';
import { Alert } from '@/components/molecules/Alert';
import { cn } from '@/lib/utils';
import { formatBytes } from './format';

export interface UploadDropzoneProps {
  selectedFile: File | null;
  maxFileBytes?: number;
  isUploading: boolean;
  progressPercent: number;
  loadedBytes: number;
  totalBytes: number;
  uploadError?: string | null;
  preflightWarning?: string | null;
  canRetry: boolean;
  uploadedReady: boolean;
  onSelectFile: (file: File | null) => void;
  onCancelUpload: () => void;
  onRetryUpload: () => void;
}

export function UploadDropzone({
  selectedFile,
  maxFileBytes,
  isUploading,
  progressPercent,
  loadedBytes,
  totalBytes,
  uploadError,
  preflightWarning,
  canRetry,
  uploadedReady,
  onSelectFile,
  onCancelUpload,
  onRetryUpload,
}: UploadDropzoneProps) {
  const inputRef = useRef<HTMLInputElement | null>(null);
  const [isDragging, setIsDragging] = useState(false);
  const [clientFileError, setClientFileError] = useState<string | null>(null);

  const validateAndSelect = (file: File | null) => {
    setClientFileError(null);
    if (!file) {
      onSelectFile(null);
      return;
    }
    const lowerName = file.name.trim().toLowerCase();
    if (!lowerName.endsWith('.mp4')) {
      setClientFileError('Định dạng tệp không hợp lệ. Vui lòng chọn tệp có đuôi .mp4.');
      onSelectFile(null);
      return;
    }
    if (file.size <= 0) {
      setClientFileError('Tệp MP4 rỗng. Vui lòng chọn tệp video hợp lệ.');
      onSelectFile(null);
      return;
    }
    if (maxFileBytes !== undefined && file.size > maxFileBytes) {
      setClientFileError(
        `Kích thước tệp (${formatBytes(file.size)}) vượt quá giới hạn tối đa ${formatBytes(maxFileBytes)}.`
      );
      onSelectFile(null);
      return;
    }
    onSelectFile(file);
  };

  const handleDrop = (event: React.DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
    if (isUploading) return;
    const file = event.dataTransfer.files?.[0] ?? null;
    validateAndSelect(file);
  };

  const handleDragOver = (event: React.DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    if (!isUploading) {
      setIsDragging(true);
    }
  };

  const handleDragLeave = (event: React.DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.stopPropagation();
    setIsDragging(false);
  };

  return (
    <div className="space-y-3">
      <div
        onDrop={handleDrop}
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        className={cn(
          'rounded-lg border-2 border-dashed border-border p-6 text-center transition-colors',
          isDragging ? 'bg-primary-light/40' : 'bg-background/60',
          isUploading && 'opacity-75'
        )}
      >
        <input
          ref={inputRef}
          type="file"
          accept=".mp4,video/mp4"
          className="sr-only"
          aria-label="Chọn tệp video MP4"
          disabled={isUploading}
          onChange={(event) => {
            const file = event.target.files?.[0] ?? null;
            validateAndSelect(file);
            event.target.value = '';
          }}
        />

        {!selectedFile ? (
          <div className="flex flex-col items-center space-y-3">
            <div className="flex h-12 w-12 items-center justify-center rounded-md border border-border bg-surface shadow-subtle">
              <UploadCloud className="h-6 w-6 text-foreground" aria-hidden="true" />
            </div>
            <div className="space-y-1">
              <p className="text-sm font-extrabold text-foreground">
                Kéo thả tệp MP4 vào đây hoặc chọn từ máy tính
              </p>
              <p className="text-xs text-ink-muted">
                Chỉ hỗ trợ định dạng <code className="font-mono font-bold">.mp4</code>
                {maxFileBytes !== undefined
                  ? ` · Dung lượng tối đa ${formatBytes(maxFileBytes)}`
                  : ''}
              </p>
            </div>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => inputRef.current?.click()}
            >
              Chọn tệp MP4
            </Button>
          </div>
        ) : (
          <div className="flex flex-col sm:flex-row items-start sm:items-center justify-between gap-3 text-left">
            <div className="flex items-center gap-3 min-w-0">
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md border border-border bg-primary">
                <FileVideo className="h-5 w-5 text-primary-foreground" aria-hidden="true" />
              </div>
              <div className="min-w-0">
                <p className="text-sm font-extrabold text-foreground truncate">
                  {selectedFile.name}
                </p>
                <p className="text-xs font-mono text-ink-muted">
                  {formatBytes(selectedFile.size)}
                  {uploadedReady ? ' · Đã tải lên sẵn sàng' : ''}
                </p>
              </div>
            </div>

            {!isUploading && (
              <div className="flex items-center gap-2 shrink-0">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => inputRef.current?.click()}
                >
                  Đổi tệp
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    setClientFileError(null);
                    onSelectFile(null);
                  }}
                  aria-label="Bỏ chọn tệp MP4"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </Button>
              </div>
            )}
          </div>
        )}
      </div>

      {clientFileError && (
        <Alert type="error" title="Tệp không hợp lệ">
          {clientFileError}
        </Alert>
      )}

      {preflightWarning && (
        <Alert type="warning" title="Cảnh báo khả năng phát trên trình duyệt">
          {preflightWarning}
        </Alert>
      )}

      {(isUploading || (progressPercent > 0 && !uploadedReady && !uploadError)) && (
        <div
          className="rounded-md border-[1.5px] border-border bg-surface p-4 space-y-2.5"
          aria-live="polite"
        >
          <div className="flex items-center justify-between text-xs font-bold text-foreground">
            <span>Đang tải video lên máy chủ...</span>
            <span className="font-mono tabular-nums">
              {progressPercent}% ({formatBytes(loadedBytes)} / {formatBytes(totalBytes || selectedFile?.size || 0)})
            </span>
          </div>
          <Progress
            value={progressPercent}
            aria-label={`Tiến độ tải lên ${progressPercent}%`}
          />
          <div className="flex justify-end">
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={onCancelUpload}
            >
              Hủy tải lên
            </Button>
          </div>
        </div>
      )}

      {uploadError && (
        <Alert type="error" title="Tải video thất bại">
          <div className="space-y-3">
            <p>{uploadError}</p>
            {canRetry && (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={onRetryUpload}
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Thử lại
              </Button>
            )}
          </div>
        </Alert>
      )}
    </div>
  );
}
