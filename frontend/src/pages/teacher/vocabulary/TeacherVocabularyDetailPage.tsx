import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  createVocabularyCard,
  deleteVocabularyCard,
  deleteVocabularyDeck,
  downloadVocabularyCsv,
  getVocabularyDeckDetail,
  publishVocabularyDeck,
  reorderVocabularyCards,
  restoreVocabularyCard,
  transitionVocabularyDeck,
  updateVocabularyCard,
  updateVocabularyDeck,
} from '@/api/vocabulary';
import {
  CardInputRequest,
  FlashcardDetailView,
  PublishDeckRequest,
  VOCABULARY_CATEGORIES,
  VOCABULARY_CATEGORY_LABELS,
  VOCABULARY_CEFR_LEVELS,
  VOCABULARY_FIELD_LIMITS,
} from '@/types/vocabulary';
import { formatVocabularyError } from '@/features/teacher/vocabulary/vocabularyErrors';
import { PublishDeckDialog } from '@/features/teacher/vocabulary/PublishDeckDialog';
import { CardFormDialog } from '@/features/teacher/vocabulary/CardFormDialog';
import { VocabularyCsvImportDialog } from '@/features/teacher/vocabulary/VocabularyCsvImportDialog';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Input } from '@/components/atoms/Input';
import {
  AlertCircle,
  Archive,
  ArchiveRestore,
  ArrowDown,
  ArrowLeft,
  ArrowUp,
  CheckCircle2,
  Edit2,
  Globe,
  Lock,
  Plus,
  RefreshCw,
  RotateCcw,
  Trash2,
} from 'lucide-react';

export function TeacherVocabularyDetailPage() {
  const { deckId = '' } = useParams<{ deckId: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [includeDeleted, setIncludeDeleted] = useState(false);
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [category, setCategory] = useState('BUSINESS');
  const [cefrLevel, setCefrLevel] = useState('B1');

  const [feedbackError, setFeedbackError] = useState<string | null>(null);
  const [isStaleConflict, setIsStaleConflict] = useState(false);
  const [feedbackSuccess, setFeedbackSuccess] = useState<string | null>(null);

  const [publishOpen, setPublishOpen] = useState(false);
  const [publishError, setPublishError] = useState<string | null>(null);
  const [confirmDeleteOpen, setConfirmDeleteOpen] = useState(false);
  const [csvImportOpen, setCsvImportOpen] = useState(false);

  const [cardDialogOpen, setCardDialogOpen] = useState(false);
  const [editingCard, setEditingCard] = useState<FlashcardDetailView | null>(null);
  const [cardDialogError, setCardDialogError] = useState<string | null>(null);

  const metaLockRef = useRef(false);
  const lifecycleLockRef = useRef(false);
  const cardOrderLockRef = useRef(false);

  const detailQuery = useQuery({
    queryKey: ['teacher', 'vocabulary', 'detail', deckId, includeDeleted],
    queryFn: () => getVocabularyDeckDetail(deckId, includeDeleted),
    enabled: Boolean(deckId),
    placeholderData: keepPreviousData,
  });

  const deck = detailQuery.data?.deck;
  const cards = detailQuery.data?.cards ?? [];

  useEffect(() => {
    if (deck) {
      setTitle(deck.title);
      setDescription(deck.description ?? '');
      setCategory(deck.category);
      setCefrLevel(deck.cefrLevel);
    }
    // Only sync form from server when switching decks or when deck.version changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [deck?.deckId, deck?.version]);

  const invalidateDetail = () => Promise.all([
    queryClient.invalidateQueries({
      queryKey: ['teacher', 'vocabulary', 'detail', deckId],
    }),
    queryClient.invalidateQueries({
      queryKey: ['teacher', 'vocabulary', 'mine'],
    }),
  ]);

  const handleMutationError = (err: unknown) => {
    const formatted = formatVocabularyError(err);
    if (formatted.isUnauthorized) {
      navigate('/login');
      return;
    }
    setFeedbackSuccess(null);
    setFeedbackError(formatted.message);
    setIsStaleConflict(formatted.isStaleVersion);
  };

  const exportCsvMutation = useMutation({
    mutationFn: () => downloadVocabularyCsv(deckId),
    onError: handleMutationError,
  });

  const updateMetaMutation = useMutation({
    mutationFn: ({
      version,
      payload,
    }: {
      version: number;
      payload: { title: string; description: string; category: string; cefrLevel: string };
    }) => updateVocabularyDeck(deckId, version, payload),
    onSuccess: () => {
      setFeedbackError(null);
      setIsStaleConflict(false);
      setFeedbackSuccess('Đã lưu thông tin bộ từ vựng.');
      invalidateDetail();
    },
    onError: handleMutationError,
    onSettled: () => {
      metaLockRef.current = false;
    },
  });

  const publishMutation = useMutation({
    mutationFn: ({ version, payload }: { version: number; payload: PublishDeckRequest }) =>
      publishVocabularyDeck(deckId, version, payload),
    onSuccess: () => {
      setPublishOpen(false);
      setPublishError(null);
      setFeedbackError(null);
      setIsStaleConflict(false);
      setFeedbackSuccess('Đã đăng công khai bộ từ vựng.');
      invalidateDetail();
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      if (formatted.isStaleVersion) {
        setPublishOpen(false);
        setPublishError(null);
        setFeedbackError(formatted.message);
        setIsStaleConflict(true);
        invalidateDetail();
        return;
      }
      setPublishError(formatted.message);
    },
  });

  const transitionMutation = useMutation({
    mutationFn: ({
      version,
      action,
    }: {
      version: number;
      action: 'unpublish' | 'archive' | 'unarchive' | 'restore';
    }) => transitionVocabularyDeck(deckId, version, action),
    onSuccess: (_, vars) => {
      setFeedbackError(null);
      setIsStaleConflict(false);
      const labels: Record<typeof vars.action, string> = {
        unpublish: 'Đã gỡ đăng bộ từ vựng về chế độ riêng tư.',
        archive: 'Đã lưu trữ bộ từ vựng.',
        unarchive: 'Đã bỏ lưu trữ bộ từ vựng.',
        restore: 'Đã khôi phục bộ từ vựng về trạng thái hoạt động (riêng tư).',
      };
      setFeedbackSuccess(labels[vars.action]);
      invalidateDetail();
    },
    onError: handleMutationError,
    onSettled: () => {
      lifecycleLockRef.current = false;
    },
  });

  const deleteDeckMutation = useMutation({
    mutationFn: (version: number) => deleteVocabularyDeck(deckId, version),
    onSuccess: () => {
      setConfirmDeleteOpen(false);
      invalidateDetail();
      navigate('/teacher/vocabulary');
    },
    onError: (err) => {
      setConfirmDeleteOpen(false);
      handleMutationError(err);
    },
    onSettled: () => {
      lifecycleLockRef.current = false;
    },
  });

  const createCardMutation = useMutation({
    mutationFn: (payload: CardInputRequest) => createVocabularyCard(deckId, payload),
    onSuccess: () => {
      setCardDialogOpen(false);
      setCardDialogError(null);
      setFeedbackError(null);
      setFeedbackSuccess('Đã thêm thẻ từ vựng mới.');
      return invalidateDetail();
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      setCardDialogError(formatted.message);
    },
  });

  const updateCardMutation = useMutation({
    mutationFn: ({
      cardId,
      contentVersion,
      payload,
    }: {
      cardId: string;
      contentVersion: number;
      payload: CardInputRequest;
    }) => updateVocabularyCard(deckId, cardId, contentVersion, payload),
    onSuccess: () => {
      setCardDialogOpen(false);
      setEditingCard(null);
      setCardDialogError(null);
      setFeedbackError(null);
      setFeedbackSuccess('Đã cập nhật thẻ từ vựng.');
      return invalidateDetail();
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      if (formatted.isStaleVersion) {
        setCardDialogOpen(false);
        setEditingCard(null);
        setCardDialogError(null);
        setFeedbackError(formatted.message);
        setIsStaleConflict(true);
        invalidateDetail();
        return;
      }
      setCardDialogError(formatted.message);
    },
  });

  const deleteCardMutation = useMutation({
    mutationFn: (cardId: string) => deleteVocabularyCard(deckId, cardId),
    onSuccess: () => {
      setFeedbackError(null);
      setFeedbackSuccess('Đã xóa mềm thẻ từ vựng.');
      return invalidateDetail();
    },
    onError: handleMutationError,
  });

  const restoreCardMutation = useMutation({
    mutationFn: (cardId: string) => restoreVocabularyCard(deckId, cardId),
    onSuccess: () => {
      setFeedbackError(null);
      setFeedbackSuccess('Đã khôi phục thẻ từ vựng.');
      return invalidateDetail();
    },
    onError: handleMutationError,
  });

  const reorderMutation = useMutation({
    mutationFn: (orderedCardIds: string[]) =>
      reorderVocabularyCards(deckId, { orderedCardIds }),
    onSuccess: () => {
      setFeedbackError(null);
      setFeedbackSuccess('Đã cập nhật thứ tự thẻ.');
      return invalidateDetail();
    },
    onError: handleMutationError,
    onSettled: () => {
      cardOrderLockRef.current = false;
    },
  });

  const handleSaveMeta = (e: React.FormEvent) => {
    e.preventDefault();
    if (!deck || metaLockRef.current || updateMetaMutation.isPending) return;

    const trimmedTitle = title.trim();
    const trimmedDesc = description.trim();
    if (!trimmedTitle) {
      setFeedbackError('Tiêu đề bộ từ vựng không được để trống.');
      return;
    }
    if (trimmedTitle.length > VOCABULARY_FIELD_LIMITS.deckTitle) {
      setFeedbackError(`Tiêu đề tối đa ${VOCABULARY_FIELD_LIMITS.deckTitle} ký tự.`);
      return;
    }
    if (trimmedDesc.length > VOCABULARY_FIELD_LIMITS.deckDescription) {
      setFeedbackError(`Mô tả tối đa ${VOCABULARY_FIELD_LIMITS.deckDescription} ký tự.`);
      return;
    }

    metaLockRef.current = true;
    updateMetaMutation.mutate({
      version: deck.version ?? 0,
      payload: {
        title: trimmedTitle,
        description: trimmedDesc,
        category,
        cefrLevel,
      },
    });
  };

  const handleTransition = (action: 'unpublish' | 'archive' | 'unarchive' | 'restore') => {
    if (!deck || lifecycleLockRef.current || transitionMutation.isPending) return;
    lifecycleLockRef.current = true;
    transitionMutation.mutate({ version: deck.version ?? 0, action });
  };

  const handleCardSubmit = async (payload: CardInputRequest) => {
    try {
      if (editingCard) {
        await updateCardMutation.mutateAsync({
          cardId: editingCard.cardId,
          contentVersion: editingCard.contentVersion ?? editingCard.version ?? 1,
          payload,
        });
      } else {
        await createCardMutation.mutateAsync(payload);
      }
    } catch {
      // Handled by mutation onError
    }
  };

  const activeCards = cards.filter((c) => !c.deletedAt);

  const handleMoveCard = (cardId: string, direction: 'up' | 'down') => {
    if (cardOrderLockRef.current || reorderMutation.isPending) return;
    const idx = activeCards.findIndex((c) => c.cardId === cardId);
    if (idx < 0) return;
    const targetIdx = direction === 'up' ? idx - 1 : idx + 1;
    if (targetIdx < 0 || targetIdx >= activeCards.length) return;

    const reordered = [...activeCards];
    const [moved] = reordered.splice(idx, 1);
    reordered.splice(targetIdx, 0, moved);

    cardOrderLockRef.current = true;
    reorderMutation.mutate(reordered.map((c) => c.cardId));
  };

  const queryError = detailQuery.error ? formatVocabularyError(detailQuery.error) : null;

  useEffect(() => {
    if (queryError?.isUnauthorized) {
      navigate('/login');
    }
  }, [queryError?.isUnauthorized, navigate]);

  if (detailQuery.isLoading) {
    return (
      <div className="space-y-4" aria-busy="true">
        <div className="h-10 w-48 animate-pulse rounded bg-surface" />
        <div className="h-56 animate-pulse rounded-lg border border-border bg-surface" />
        <div className="h-64 animate-pulse rounded-lg border border-border bg-surface" />
      </div>
    );
  }

  if (queryError || !deck) {
    return (
      <Card className="border-destructive/40">
        <CardContent className="flex flex-col items-center justify-center gap-3 py-10 text-center">
          <AlertCircle className="h-8 w-8 text-destructive" />
          <p className="text-sm text-destructive">
            {queryError?.message || 'Không tìm thấy bộ từ vựng.'}
          </p>
          <div className="flex gap-2">
            <Button type="button" variant="outline" size="sm" onClick={() => navigate('/teacher/vocabulary')}>
              Quay lại danh sách
            </Button>
            <Button size="sm" onClick={() => detailQuery.refetch()}>
              Thử lại
            </Button>
          </div>
        </CardContent>
      </Card>
    );
  }

  const isRemoved = deck.status === 'REMOVED';
  const isDeleted = deck.status === 'DELETED';
  const isReadOnly = isRemoved || isDeleted;

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" variant="outline" size="sm" onClick={() => navigate('/teacher/vocabulary')}>
            <ArrowLeft className="mr-1.5 h-4 w-4" /> Danh sách
          </Button>
          <h1 className="text-2xl font-bold text-foreground">{deck.title}</h1>
          <Badge variant={deck.visibility === 'PUBLIC' ? 'default' : 'secondary'}>
            {deck.visibility ?? 'PRIVATE'}
          </Badge>
          {deck.status && <Badge variant="outline">{deck.status}</Badge>}
        </div>

        <div className="flex flex-wrap gap-2">
          {!isReadOnly && deck.status === 'ACTIVE' && deck.visibility !== 'PUBLIC' && (
            <Button
              type="button"
              onClick={() => {
                setPublishError(null);
                setPublishOpen(true);
              }}
            >
              <Globe className="mr-1.5 h-4 w-4" /> Đăng công khai
            </Button>
          )}
          {!isReadOnly && deck.status === 'ACTIVE' && deck.visibility === 'PUBLIC' && (
            <Button
              type="button"
              variant="outline"
              disabled={transitionMutation.isPending}
              onClick={() => handleTransition('unpublish')}
            >
              <Lock className="mr-1.5 h-4 w-4" /> Gỡ đăng
            </Button>
          )}
          {!isReadOnly && deck.status === 'ACTIVE' && (
            <Button
              type="button"
              variant="outline"
              disabled={transitionMutation.isPending}
              onClick={() => handleTransition('archive')}
            >
              <Archive className="mr-1.5 h-4 w-4" /> Lưu trữ
            </Button>
          )}
          {!isReadOnly && deck.status === 'ARCHIVED' && (
            <Button
              type="button"
              variant="outline"
              disabled={transitionMutation.isPending}
              onClick={() => handleTransition('unarchive')}
            >
              <ArchiveRestore className="mr-1.5 h-4 w-4" /> Bỏ lưu trữ
            </Button>
          )}
          {!isReadOnly && (
            <Button
              type="button"
              variant="outline"
              className="text-destructive hover:bg-destructive/10"
              disabled={deleteDeckMutation.isPending}
              onClick={() => setConfirmDeleteOpen(true)}
            >
              <Trash2 className="mr-1.5 h-4 w-4" /> Xóa mềm
            </Button>
          )}
          {isDeleted && (
            <Button
              type="button"
              disabled={transitionMutation.isPending}
              onClick={() => handleTransition('restore')}
            >
              <RotateCcw className="mr-1.5 h-4 w-4" /> Khôi phục bộ
            </Button>
          )}
        </div>
      </div>

      {isRemoved && (
        <div
          role="alert"
          className="rounded-md border border-destructive/40 bg-destructive/10 p-4 text-sm text-destructive"
        >
          <strong>Bộ từ vựng đã bị gỡ bởi quản trị viên</strong>
          {deck.removedReasonCode ? ` (Mã lý do: ${deck.removedReasonCode})` : ''}.
          Bạn chỉ có thể xem nội dung ở chế độ chỉ đọc.
        </div>
      )}

      {feedbackError && (
        <div
          role="alert"
          aria-live="assertive"
          className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-destructive/40 bg-destructive/10 p-3 text-sm text-destructive"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
            <span>{feedbackError}</span>
          </div>
          {isStaleConflict && (
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => {
                setFeedbackError(null);
                setIsStaleConflict(false);
                detailQuery.refetch();
              }}
            >
              <RefreshCw className="mr-1.5 h-3.5 w-3.5" /> Tải lại
            </Button>
          )}
        </div>
      )}

      {feedbackSuccess && (
        <div
          role="status"
          aria-live="polite"
          className="flex items-center gap-2 rounded-md border border-emerald-500/40 bg-emerald-500/10 p-3 text-sm text-emerald-700 dark:text-emerald-300"
        >
          <CheckCircle2 className="h-4 w-4 shrink-0" />
          <span>{feedbackSuccess}</span>
        </div>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Thông tin bộ từ vựng</CardTitle>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSaveMeta} className="space-y-4">
            <div className="space-y-1.5">
              <label htmlFor="edit-deck-title">Tiêu đề *</label>
              <Input
                id="edit-deck-title"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.deckTitle}
                disabled={isReadOnly || updateMetaMutation.isPending}
              />
            </div>

            <div className="space-y-1.5">
              <label htmlFor="edit-deck-description">Mô tả</label>
              <textarea
                id="edit-deck-description"
                rows={2}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                maxLength={VOCABULARY_FIELD_LIMITS.deckDescription}
                disabled={isReadOnly || updateMetaMutation.isPending}
                className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              />
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label htmlFor="edit-deck-category">Chủ đề</label>
                <select
                  id="edit-deck-category"
                  value={category}
                  onChange={(e) => setCategory(e.target.value)}
                  disabled={isReadOnly || updateMetaMutation.isPending}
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
                <label htmlFor="edit-deck-cefr">Trình độ CEFR</label>
                <select
                  id="edit-deck-cefr"
                  value={cefrLevel}
                  onChange={(e) => setCefrLevel(e.target.value)}
                  disabled={isReadOnly || updateMetaMutation.isPending}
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

            {!isReadOnly && (
              <div className="flex justify-end">
                <Button type="submit" disabled={updateMetaMutation.isPending}>
                  {updateMetaMutation.isPending ? 'Đang lưu...' : 'Lưu thông tin'}
                </Button>
              </div>
            )}
          </form>
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <CardTitle>Danh sách thẻ ({activeCards.length})</CardTitle>
            <p className="text-xs text-ink-muted">
              Hạn mức tối đa 1.000 thẻ/bộ và 10.000 thẻ/người dùng.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-3">
            <label className="flex items-center gap-2 text-xs font-medium text-foreground cursor-pointer">
              <input
                type="checkbox"
                checked={includeDeleted}
                onChange={(e) => setIncludeDeleted(e.target.checked)}
                className="h-4 w-4 rounded border-border"
              />
              Hiện thẻ đã xóa
            </label>
            {!isRemoved && (
              <Button type="button" variant="outline" size="sm"
                disabled={exportCsvMutation.isPending} onClick={() => exportCsvMutation.mutate()}>
                {exportCsvMutation.isPending ? 'Đang xuất…' : 'Xuất CSV'}
              </Button>
            )}
            {deck.status === 'ACTIVE' && deck.visibility === 'PRIVATE' && (
              <Button type="button" variant="outline" size="sm" onClick={() => setCsvImportOpen(true)}>
                Nhập CSV
              </Button>
            )}
            {!isReadOnly && (
              <Button
                type="button"
                size="sm"
                onClick={() => {
                  setEditingCard(null);
                  setCardDialogError(null);
                  setCardDialogOpen(true);
                }}
              >
                <Plus className="mr-1.5 h-4 w-4" /> Thêm thẻ
              </Button>
            )}
          </div>
        </CardHeader>

        <CardContent>
          {cards.length === 0 ? (
            <div className="py-10 text-center text-sm text-ink-muted">
              Bộ từ vựng chưa có thẻ nào.
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full border-collapse text-left text-sm" aria-label="Bảng thẻ từ vựng">
                <thead>
                  <tr className="border-b border-border text-xs uppercase text-ink-muted">
                    <th className="py-2.5 px-3">#</th>
                    <th className="py-2.5 px-3">Từ / IPA</th>
                    <th className="py-2.5 px-3">Loại từ</th>
                    <th className="py-2.5 px-3">Nghĩa tiếng Việt</th>
                    <th className="py-2.5 px-3">Ví dụ</th>
                    <th className="py-2.5 px-3 text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody>
                  {cards.map((card) => {
                    const isCardDeleted = Boolean(card.deletedAt);
                    const activeIdx = activeCards.findIndex((c) => c.cardId === card.cardId);
                    return (
                      <tr
                        key={card.cardId}
                        className={`border-b border-border/60 ${
                          isCardDeleted ? 'opacity-60 bg-background/50' : ''
                        }`}
                      >
                        <td className="py-3 px-3 font-mono text-xs text-ink-muted">
                          {card.position}
                        </td>
                        <td className="py-3 px-3">
                          <div className="font-semibold text-foreground">{card.englishWord}</div>
                          {card.ipa && <div className="text-xs text-ink-muted">{card.ipa}</div>}
                        </td>
                        <td className="py-3 px-3 text-xs text-ink-muted">{card.partOfSpeech}</td>
                        <td className="py-3 px-3 text-foreground">
                          <div>{card.vietnameseMeaning}</div>
                          {card.toeicTip && (
                            <div className="mt-1 text-xs text-ink-muted">Mẹo: {card.toeicTip}</div>
                          )}
                        </td>
                        <td className="py-3 px-3 text-xs text-ink-muted">
                          {card.exampleSentenceEn && <div>{card.exampleSentenceEn}</div>}
                          {card.exampleSentenceVi && <div>{card.exampleSentenceVi}</div>}
                        </td>
                        <td className="py-3 px-3 text-right">
                          {!isReadOnly && !isCardDeleted && (
                            <div className="inline-flex items-center gap-1">
                              <Button
                                type="button"
                                variant="ghost"
                                size="sm"
                                aria-label={`Di chuyển ${card.englishWord} lên`}
                                disabled={activeIdx <= 0 || reorderMutation.isPending}
                                onClick={() => handleMoveCard(card.cardId, 'up')}
                              >
                                <ArrowUp className="h-3.5 w-3.5" />
                              </Button>
                              <Button
                                type="button"
                                variant="ghost"
                                size="sm"
                                aria-label={`Di chuyển ${card.englishWord} xuống`}
                                disabled={
                                  activeIdx < 0 ||
                                  activeIdx >= activeCards.length - 1 ||
                                  reorderMutation.isPending
                                }
                                onClick={() => handleMoveCard(card.cardId, 'down')}
                              >
                                <ArrowDown className="h-3.5 w-3.5" />
                              </Button>
                              <Button
                                type="button"
                                variant="ghost"
                                size="sm"
                                aria-label={`Sửa ${card.englishWord}`}
                                onClick={() => {
                                  setEditingCard(card);
                                  setCardDialogError(null);
                                  setCardDialogOpen(true);
                                }}
                              >
                                <Edit2 className="h-3.5 w-3.5" />
                              </Button>
                              <Button
                                type="button"
                                variant="ghost"
                                size="sm"
                                aria-label={`Xóa ${card.englishWord}`}
                                disabled={deleteCardMutation.isPending}
                                onClick={() => deleteCardMutation.mutate(card.cardId)}
                                className="text-destructive hover:bg-destructive/10"
                              >
                                <Trash2 className="h-3.5 w-3.5" />
                              </Button>
                            </div>
                          )}
                          {!isReadOnly && isCardDeleted && (
                            <Button
                              type="button"
                              variant="outline"
                              size="sm"
                              disabled={restoreCardMutation.isPending}
                              onClick={() => restoreCardMutation.mutate(card.cardId)}
                            >
                              <RotateCcw className="mr-1 h-3.5 w-3.5" /> Khôi phục
                            </Button>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      <PublishDeckDialog
        open={publishOpen}
        onClose={() => setPublishOpen(false)}
        onSubmit={async (payload) => {
          try {
            await publishMutation.mutateAsync({
              version: deck.version ?? 0,
              payload,
            });
          } catch {
            // Handled by mutation onError
          }
        }}
        initialLicense={deck.license}
        initialAuthorAttribution={deck.authorAttribution}
        initialSourceNote={deck.sourceNote}
        isCopiedDeck={Boolean(deck.copiedFromDeckId)}
        serverError={publishError}
        isSubmitting={publishMutation.isPending}
      />

      <CardFormDialog
        open={cardDialogOpen}
        onClose={() => {
          setCardDialogOpen(false);
          setEditingCard(null);
        }}
        onSubmit={handleCardSubmit}
        editingCard={editingCard}
        serverError={cardDialogError}
        isSubmitting={createCardMutation.isPending || updateCardMutation.isPending}
      />

      {csvImportOpen && (
        <VocabularyCsvImportDialog
          key={deckId}
          deckId={deckId}
          version={deck.version ?? 0}
          onClose={() => setCsvImportOpen(false)}
          onUnauthorized={() => navigate('/login')}
          onStale={async () => { await detailQuery.refetch({ throwOnError: true }); }}
          onImported={async (created) => {
            await invalidateDetail();
            setCsvImportOpen(false);
            setFeedbackError(null);
            setIsStaleConflict(false);
            setFeedbackSuccess(`Đã nhập ${created} thẻ từ vựng.`);
          }}
        />
      )}

      {confirmDeleteOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="confirm-delete-detail-title"
        >
          <div className="w-full max-w-md rounded-lg border border-border bg-surface p-6 shadow-xl space-y-4">
            <h2 id="confirm-delete-detail-title" className="text-lg font-bold text-foreground">
              Xác nhận xóa mềm bộ từ vựng
            </h2>
            <p className="text-sm text-ink-muted">
              Bộ từ vựng <strong className="text-foreground">{deck.title}</strong> sẽ được chuyển vào thùng rác và có thể khôi phục trong vòng 30 ngày.
            </p>
            <div className="flex justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                onClick={() => setConfirmDeleteOpen(false)}
                disabled={deleteDeckMutation.isPending}
              >
                Hủy
              </Button>
              <Button
                type="button"
                variant="destructive"
                disabled={deleteDeckMutation.isPending}
                onClick={() => deleteDeckMutation.mutate(deck.version ?? 0)}
              >
                {deleteDeckMutation.isPending ? 'Đang xóa...' : 'Xác nhận xóa'}
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
