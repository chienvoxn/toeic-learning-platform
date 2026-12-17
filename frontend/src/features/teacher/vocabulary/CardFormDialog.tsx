import { useEffect, useRef, useState } from 'react';
import {
  CardInputRequest,
  FlashcardDetailView,
  VOCABULARY_FIELD_LIMITS,
} from '@/types/vocabulary';
import { Button } from '@/components/atoms/Button';
import { Input } from '@/components/atoms/Input';
import { AlertCircle, X } from 'lucide-react';

interface CardFormDialogProps {
  open: boolean;
  onClose: () => void;
  onSubmit: (payload: CardInputRequest) => Promise<void>;
  editingCard?: FlashcardDetailView | null;
  serverError?: string | null;
  isSubmitting?: boolean;
}

export function CardFormDialog({
  open,
  onClose,
  onSubmit,
  editingCard,
  serverError,
  isSubmitting = false,
}: CardFormDialogProps) {
  const [englishWord, setEnglishWord] = useState('');
  const [ipa, setIpa] = useState('');
  const [partOfSpeech, setPartOfSpeech] = useState('');
  const [vietnameseMeaning, setVietnameseMeaning] = useState('');
  const [exampleSentenceEn, setExampleSentenceEn] = useState('');
  const [exampleSentenceVi, setExampleSentenceVi] = useState('');
  const [toeicTip, setToeicTip] = useState('');
  const [clientError, setClientError] = useState<string | null>(null);
  const submitLockRef = useRef(false);

  useEffect(() => {
    if (open) {
      setEnglishWord(editingCard?.englishWord ?? '');
      setIpa(editingCard?.ipa ?? '');
      setPartOfSpeech(editingCard?.partOfSpeech ?? '');
      setVietnameseMeaning(editingCard?.vietnameseMeaning ?? '');
      setExampleSentenceEn(editingCard?.exampleSentenceEn ?? '');
      setExampleSentenceVi(editingCard?.exampleSentenceVi ?? '');
      setToeicTip(editingCard?.toeicTip ?? '');
      setClientError(null);
      submitLockRef.current = false;
    }
  }, [open, editingCard]);

  if (!open) return null;

  const validate = (): string | null => {
    if (!englishWord.trim()) return 'Vui lòng nhập từ tiếng Anh.';
    if (englishWord.trim().length > VOCABULARY_FIELD_LIMITS.englishWord) {
      return `Từ tiếng Anh tối đa ${VOCABULARY_FIELD_LIMITS.englishWord} ký tự.`;
    }
    if (ipa.trim().length > VOCABULARY_FIELD_LIMITS.ipa) {
      return `Phiên âm IPA tối đa ${VOCABULARY_FIELD_LIMITS.ipa} ký tự.`;
    }
    if (partOfSpeech.trim().length > VOCABULARY_FIELD_LIMITS.partOfSpeech) {
      return `Loại từ tối đa ${VOCABULARY_FIELD_LIMITS.partOfSpeech} ký tự.`;
    }
    if (!vietnameseMeaning.trim()) return 'Vui lòng nhập nghĩa tiếng Việt.';
    if (vietnameseMeaning.trim().length > VOCABULARY_FIELD_LIMITS.vietnameseMeaning) {
      return `Nghĩa tiếng Việt tối đa ${VOCABULARY_FIELD_LIMITS.vietnameseMeaning} ký tự.`;
    }
    if (exampleSentenceEn.trim().length > VOCABULARY_FIELD_LIMITS.exampleSentenceEn) {
      return `Ví dụ tiếng Anh tối đa ${VOCABULARY_FIELD_LIMITS.exampleSentenceEn} ký tự.`;
    }
    if (exampleSentenceVi.trim().length > VOCABULARY_FIELD_LIMITS.exampleSentenceVi) {
      return `Ví dụ tiếng Việt tối đa ${VOCABULARY_FIELD_LIMITS.exampleSentenceVi} ký tự.`;
    }
    if (toeicTip.trim().length > VOCABULARY_FIELD_LIMITS.toeicTip) {
      return `Mẹo TOEIC tối đa ${VOCABULARY_FIELD_LIMITS.toeicTip} ký tự.`;
    }
    return null;
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (submitLockRef.current || isSubmitting) return;

    const err = validate();
    if (err) {
      setClientError(err);
      return;
    }

    setClientError(null);
    submitLockRef.current = true;
    try {
      await onSubmit({
        englishWord: englishWord.trim(),
        ipa: ipa.trim(),
        partOfSpeech: partOfSpeech.trim(),
        vietnameseMeaning: vietnameseMeaning.trim(),
        exampleSentenceEn: exampleSentenceEn.trim(),
        exampleSentenceVi: exampleSentenceVi.trim(),
        toeicTip: toeicTip.trim() || null,
      });
    } finally {
      submitLockRef.current = false;
    }
  };

  const displayError = clientError || serverError;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4 overflow-y-auto"
      role="dialog"
      aria-modal="true"
      aria-labelledby="card-form-dialog-title"
    >
      <div className="w-full max-w-2xl rounded-lg border border-border bg-surface p-6 shadow-xl my-8">
        <div className="mb-4 flex items-center justify-between">
          <h2 id="card-form-dialog-title" className="text-lg font-bold text-foreground">
            {editingCard ? 'Chỉnh sửa thẻ từ vựng' : 'Thêm thẻ từ vựng mới'}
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
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
            <div className="space-y-1.5">
              <label htmlFor="card-english-word">Từ tiếng Anh *</label>
              <Input
                id="card-english-word"
                value={englishWord}
                onChange={(e) => setEnglishWord(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.englishWord}
                placeholder="negotiate"
                disabled={isSubmitting}
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="card-ipa">Phiên âm IPA</label>
              <Input
                id="card-ipa"
                value={ipa}
                onChange={(e) => setIpa(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.ipa}
                placeholder="/nɪˈɡoʊ.ʃi.eɪt/"
                disabled={isSubmitting}
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="card-pos">Loại từ</label>
              <Input
                id="card-pos"
                value={partOfSpeech}
                onChange={(e) => setPartOfSpeech(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.partOfSpeech}
                placeholder="verb"
                disabled={isSubmitting}
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="card-meaning">Nghĩa tiếng Việt *</label>
            <Input
              id="card-meaning"
              value={vietnameseMeaning}
              onChange={(e) => setVietnameseMeaning(e.target.value)}
              maxLength={VOCABULARY_FIELD_LIMITS.vietnameseMeaning}
              placeholder="đàm phán, thương lượng"
              disabled={isSubmitting}
            />
          </div>

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <label htmlFor="card-example-en">Ví dụ tiếng Anh</label>
              <textarea
                id="card-example-en"
                rows={2}
                value={exampleSentenceEn}
                onChange={(e) => setExampleSentenceEn(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.exampleSentenceEn}
                placeholder="We will negotiate the contract tomorrow."
                disabled={isSubmitting}
                className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="card-example-vi">Ví dụ tiếng Việt</label>
              <textarea
                id="card-example-vi"
                rows={2}
                value={exampleSentenceVi}
                onChange={(e) => setExampleSentenceVi(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.exampleSentenceVi}
                placeholder="Chúng tôi sẽ đàm phán hợp đồng vào ngày mai."
                disabled={isSubmitting}
                className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="card-toeic-tip">Mẹo TOEIC (tùy chọn)</label>
            <Input
              id="card-toeic-tip"
              value={toeicTip}
              onChange={(e) => setToeicTip(e.target.value)}
              maxLength={VOCABULARY_FIELD_LIMITS.toeicTip}
              placeholder="Thường đi với 'contract', 'terms', 'price' trong Part 5 & 7."
              disabled={isSubmitting}
            />
          </div>

          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={onClose} disabled={isSubmitting}>
              Hủy
            </Button>
            <Button type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Đang lưu...' : editingCard ? 'Lưu thay đổi' : 'Thêm thẻ'}
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}
