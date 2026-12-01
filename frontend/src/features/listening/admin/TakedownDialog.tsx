import { useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { AdminLessonItem, TakedownReasonCode } from '@/types/listening';
import { REASON_LABELS } from './formatters';

export const MAX_TAKEDOWN_NOTE_LENGTH = 500;

const REASON_OPTIONS: TakedownReasonCode[] = [
  'COPYRIGHT',
  'ABUSE',
  'ILLEGAL',
  'OTHER',
];

interface TakedownDialogProps {
  lesson: AdminLessonItem;
  isSubmitting: boolean;
  onConfirm: (reasonCode: TakedownReasonCode, note?: string) => void;
  onCancel: () => void;
}

export function TakedownDialog({
  lesson,
  isSubmitting,
  onConfirm,
  onCancel,
}: TakedownDialogProps) {
  const [reasonCode, setReasonCode] = useState<TakedownReasonCode | ''>('');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!reasonCode) {
      setError('Vui lòng chọn lý do gỡ bài.');
      return;
    }
    if (note.length > MAX_TAKEDOWN_NOTE_LENGTH) {
      setError(`Ghi chú không được vượt quá ${MAX_TAKEDOWN_NOTE_LENGTH} ký tự.`);
      return;
    }
    setError(null);
    const trimmedNote = note.trim();
    onConfirm(reasonCode, trimmedNote.length > 0 ? trimmedNote : undefined);
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="takedown-dialog-title"
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
    >
      <div className="w-full max-w-md rounded-md border-2 border-border bg-surface p-6 shadow-brutal">
        <h3
          id="takedown-dialog-title"
          className="text-lg font-extrabold text-foreground"
        >
          Gỡ bài nghe
        </h3>
        <p className="mt-1 text-sm text-ink-muted">
          Bài nghe: <span className="font-semibold text-foreground">{lesson.title}</span>
        </p>

        <form onSubmit={handleSubmit} className="mt-4 space-y-4">
          <div>
            <label
              htmlFor="takedown-reason"
              className="block text-sm font-bold text-foreground"
            >
              Lý do gỡ bài <span className="text-destructive">*</span>
            </label>
            <select
              id="takedown-reason"
              value={reasonCode}
              onChange={(e) => {
                setReasonCode(e.target.value as TakedownReasonCode | '');
                setError(null);
              }}
              disabled={isSubmitting}
              className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary"
            >
              <option value="">-- Chọn lý do --</option>
              {REASON_OPTIONS.map((code) => (
                <option key={code} value={code}>
                  {REASON_LABELS[code]}
                </option>
              ))}
            </select>
          </div>

          <div>
            <div className="flex items-center justify-between">
              <label
                htmlFor="takedown-note"
                className="block text-sm font-bold text-foreground"
              >
                Ghi chú kiểm duyệt (tùy chọn)
              </label>
              <span className="text-xs text-ink-muted">
                {note.length}/{MAX_TAKEDOWN_NOTE_LENGTH}
              </span>
            </div>
            <textarea
              id="takedown-note"
              rows={3}
              maxLength={MAX_TAKEDOWN_NOTE_LENGTH}
              value={note}
              onChange={(e) => setNote(e.target.value)}
              disabled={isSubmitting}
              placeholder="Nhập ghi chú nội bộ (tối đa 500 ký tự)..."
              className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary"
            />
          </div>

          {error && (
            <p role="alert" className="text-sm font-semibold text-destructive">
              {error}
            </p>
          )}

          <div className="flex items-center justify-end gap-2 pt-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={onCancel}
              disabled={isSubmitting}
            >
              Hủy
            </Button>
            <Button
              type="submit"
              variant="destructive"
              size="sm"
              disabled={isSubmitting}
            >
              {isSubmitting ? 'Đang xử lý...' : 'Xác nhận gỡ bài'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
