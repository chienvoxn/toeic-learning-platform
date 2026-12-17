import { useEffect, useRef, useState } from 'react';
import {
  DeckLicense,
  PublishDeckRequest,
  VOCABULARY_FIELD_LIMITS,
} from '@/types/vocabulary';
import { Button } from '@/components/atoms/Button';
import { Input } from '@/components/atoms/Input';
import { AlertCircle, X } from 'lucide-react';

interface PublishDeckDialogProps {
  open: boolean;
  onClose: () => void;
  onSubmit: (payload: PublishDeckRequest) => Promise<void>;
  initialLicense?: string | null;
  initialAuthorAttribution?: string | null;
  initialSourceNote?: string | null;
  isCopiedDeck?: boolean;
  serverError?: string | null;
  isSubmitting?: boolean;
}

const LICENSE_OPTIONS: Array<{ value: DeckLicense; label: string }> = [
  { value: 'OWNER_CREATED', label: 'Tự biên soạn (OWNER_CREATED)' },
  { value: 'CC0', label: 'Phạm vi công cộng (CC0)' },
  { value: 'CC_BY', label: 'Ghi công tác giả (CC_BY)' },
  { value: 'CC_BY_SA', label: 'Ghi công - Chia sẻ tương tự (CC_BY_SA)' },
  { value: 'OTHER_DECLARED', label: 'Giấy phép khác đã khai báo (OTHER_DECLARED)' },
];

export function PublishDeckDialog({
  open,
  onClose,
  onSubmit,
  initialLicense,
  initialAuthorAttribution,
  initialSourceNote,
  isCopiedDeck = false,
  serverError,
  isSubmitting = false,
}: PublishDeckDialogProps) {
  const [license, setLicense] = useState<DeckLicense>(
    (initialLicense as DeckLicense) || 'OWNER_CREATED'
  );
  const [authorAttribution, setAuthorAttribution] = useState(
    initialAuthorAttribution || ''
  );
  const [sourceNote, setSourceNote] = useState(initialSourceNote || '');
  const [rightsConfirmed, setRightsConfirmed] = useState(false);
  const [clientError, setClientError] = useState<string | null>(null);
  const submitLockRef = useRef(false);

  useEffect(() => {
    if (open) {
      setLicense((initialLicense as DeckLicense) || 'OWNER_CREATED');
      setAuthorAttribution(initialAuthorAttribution || '');
      setSourceNote(initialSourceNote || '');
      setRightsConfirmed(false);
      setClientError(null);
      submitLockRef.current = false;
    }
  }, [open, initialLicense, initialAuthorAttribution, initialSourceNote]);

  if (!open) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (submitLockRef.current || isSubmitting) return;

    if (isCopiedDeck) {
      setClientError('Bộ từ vựng sao chép không thể đăng công khai lại.');
      return;
    }
    if (!license) {
      setClientError('Vui lòng chọn giấy phép.');
      return;
    }
    if (!authorAttribution.trim()) {
      setClientError('Vui lòng nhập tên người ghi công.');
      return;
    }
    if (authorAttribution.trim().length > VOCABULARY_FIELD_LIMITS.authorAttribution) {
      setClientError(
        `Người ghi công tối đa ${VOCABULARY_FIELD_LIMITS.authorAttribution} ký tự.`
      );
      return;
    }
    if (sourceNote.trim().length > VOCABULARY_FIELD_LIMITS.sourceNote) {
      setClientError(
        `Ghi chú nguồn tối đa ${VOCABULARY_FIELD_LIMITS.sourceNote} ký tự.`
      );
      return;
    }
    if (!rightsConfirmed) {
      setClientError('Vui lòng tích xác nhận bạn có quyền sử dụng và chia sẻ nội dung này.');
      return;
    }

    setClientError(null);
    submitLockRef.current = true;
    try {
      await onSubmit({
        license,
        authorAttribution: authorAttribution.trim(),
        sourceNote: sourceNote.trim() || undefined,
        rightsConfirmed: true,
      });
    } finally {
      submitLockRef.current = false;
    }
  };

  const displayError = clientError || serverError;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="publish-deck-dialog-title"
    >
      <div className="w-full max-w-lg rounded-lg border border-border bg-surface p-6 shadow-xl">
        <div className="mb-4 flex items-center justify-between">
          <h2 id="publish-deck-dialog-title" className="text-lg font-bold text-foreground">
            Đăng công khai bộ từ vựng
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="Đóng hộp thoại"
            className="rounded-md p-1 text-ink-muted hover:bg-background hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {isCopiedDeck && (
          <div className="mb-4 rounded-md border border-warning bg-warning/10 p-3 text-sm text-warning-foreground">
            Bộ từ vựng này được sao chép từ bộ khác nên không thể đăng công khai lại (COPY_NOT_PUBLISHABLE).
          </div>
        )}

        {displayError && (
          <div
            role="alert"
            aria-live="assertive"
            className="mb-4 flex items-start gap-2 rounded-md border border-destructive/40 bg-destructive/10 p-3 text-sm text-destructive"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
            <span>{displayError}</span>
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="space-y-1.5">
            <label htmlFor="publish-license">Giấy phép *</label>
            <select
              id="publish-license"
              value={license}
              onChange={(e) => setLicense(e.target.value as DeckLicense)}
              disabled={isCopiedDeck || isSubmitting}
              className="flex h-10 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              {LICENSE_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="publish-attribution">Người ghi công *</label>
            <Input
              id="publish-attribution"
              value={authorAttribution}
              onChange={(e) => setAuthorAttribution(e.target.value)}
              maxLength={VOCABULARY_FIELD_LIMITS.authorAttribution}
              placeholder="Ví dụ: Giảng viên Nguyễn Văn A"
              disabled={isCopiedDeck || isSubmitting}
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="publish-source-note">Ghi chú nguồn (tùy chọn)</label>
            <textarea
              id="publish-source-note"
              rows={3}
              value={sourceNote}
              onChange={(e) => setSourceNote(e.target.value)}
              maxLength={VOCABULARY_FIELD_LIMITS.sourceNote}
              placeholder="Ghi chú nguồn tham khảo hoặc tài liệu gốc..."
              disabled={isCopiedDeck || isSubmitting}
              className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            />
          </div>

          <label className="flex items-start gap-2.5 text-sm text-foreground cursor-pointer">
            <input
              type="checkbox"
              checked={rightsConfirmed}
              onChange={(e) => setRightsConfirmed(e.target.checked)}
              disabled={isCopiedDeck || isSubmitting}
              className="mt-1 h-4 w-4 rounded border-border text-primary focus-visible:ring-2 focus-visible:ring-ring"
            />
            <span>
              Tôi xác nhận có đủ quyền hợp pháp để đăng công khai và chia sẻ bộ từ vựng này theo giấy phép đã chọn.
            </span>
          </label>

          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={onClose} disabled={isSubmitting}>
              Hủy
            </Button>
            <Button type="submit" disabled={isCopiedDeck || isSubmitting}>
              {isSubmitting ? 'Đang đăng...' : 'Xác nhận đăng'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
