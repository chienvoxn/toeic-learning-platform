import { useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import { createVocabularyDeck } from '@/api/vocabulary';
import {
  VOCABULARY_CATEGORIES,
  VOCABULARY_CATEGORY_LABELS,
  VOCABULARY_CEFR_LEVELS,
  VOCABULARY_FIELD_LIMITS,
} from '@/types/vocabulary';
import { formatVocabularyError } from '@/features/teacher/vocabulary/vocabularyErrors';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Input } from '@/components/atoms/Input';
import { AlertCircle, ArrowLeft } from 'lucide-react';

export function TeacherVocabularyCreatePage() {
  const navigate = useNavigate();
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [category, setCategory] = useState<string>('BUSINESS');
  const [cefrLevel, setCefrLevel] = useState<string>('B1');
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const submitLockRef = useRef(false);

  const createMutation = useMutation({
    mutationFn: createVocabularyDeck,
    onSuccess: (created) => {
      navigate(`/teacher/vocabulary/${created.deck.deckId}`);
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      setErrorMessage(formatted.message);
    },
    onSettled: () => {
      submitLockRef.current = false;
    },
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (submitLockRef.current || createMutation.isPending) return;

    const trimmedTitle = title.trim();
    const trimmedDesc = description.trim();

    if (!trimmedTitle) {
      setErrorMessage('Vui lòng nhập tiêu đề bộ từ vựng.');
      return;
    }
    if (trimmedTitle.length > VOCABULARY_FIELD_LIMITS.deckTitle) {
      setErrorMessage(`Tiêu đề tối đa ${VOCABULARY_FIELD_LIMITS.deckTitle} ký tự.`);
      return;
    }
    if (trimmedDesc.length > VOCABULARY_FIELD_LIMITS.deckDescription) {
      setErrorMessage(`Mô tả tối đa ${VOCABULARY_FIELD_LIMITS.deckDescription} ký tự.`);
      return;
    }

    setErrorMessage(null);
    submitLockRef.current = true;
    createMutation.mutate({
      title: trimmedTitle,
      description: trimmedDesc,
      category,
      cefrLevel,
    });
  };

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <div className="flex items-center gap-3">
        <Button type="button" variant="outline" size="sm" onClick={() => navigate('/teacher/vocabulary')}>
          <ArrowLeft className="mr-1.5 h-4 w-4" /> Quay lại
        </Button>
        <h1 className="text-2xl font-bold text-foreground">Tạo bộ từ vựng mới</h1>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Thông tin bộ từ vựng</CardTitle>
        </CardHeader>
        <CardContent>
          {errorMessage && (
            <div
              role="alert"
              aria-live="assertive"
              className="mb-4 flex items-start gap-2 rounded-md border border-destructive/40 bg-destructive/10 p-3 text-sm text-destructive"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
              <span>{errorMessage}</span>
            </div>
          )}

          <form onSubmit={handleSubmit} className="space-y-4">
            <div className="space-y-1.5">
              <label htmlFor="deck-title">Tiêu đề *</label>
              <Input
                id="deck-title"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.deckTitle}
                placeholder="Ví dụ: Từ vựng hợp đồng thương mại TOEIC"
                disabled={createMutation.isPending}
              />
            </div>

            <div className="space-y-1.5">
              <label htmlFor="deck-description">Mô tả</label>
              <textarea
                id="deck-description"
                rows={3}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.deckDescription}
                placeholder="Mô tả ngắn gọn mục tiêu và đối tượng của bộ từ vựng..."
                disabled={createMutation.isPending}
                className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              />
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label htmlFor="deck-category">Chủ đề *</label>
                <select
                  id="deck-category"
                  value={category}
                  onChange={(e) => setCategory(e.target.value)}
                  disabled={createMutation.isPending}
                  className="flex h-10 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  {VOCABULARY_CATEGORIES.map((cat) => (
                    <option key={cat} value={cat}>
                      {VOCABULARY_CATEGORY_LABELS[cat]}
                    </option>
                  ))}
                </select>
              </div>

              <div className="space-y-1.5">
                <label htmlFor="deck-cefr">Trình độ CEFR *</label>
                <select
                  id="deck-cefr"
                  value={cefrLevel}
                  onChange={(e) => setCefrLevel(e.target.value)}
                  disabled={createMutation.isPending}
                  className="flex h-10 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  {VOCABULARY_CEFR_LEVELS.map((lvl) => (
                    <option key={lvl} value={lvl}>
                      {lvl}
                    </option>
                  ))}
                </select>
              </div>
            </div>

            <div className="flex justify-end gap-2 pt-2">
              <Button
                type="button"
                variant="outline"
                disabled={createMutation.isPending}
                onClick={() => navigate('/teacher/vocabulary')}
              >
                Hủy
              </Button>
              <Button type="submit" disabled={createMutation.isPending}>
                {createMutation.isPending ? 'Đang tạo...' : 'Tạo bộ từ vựng'}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
