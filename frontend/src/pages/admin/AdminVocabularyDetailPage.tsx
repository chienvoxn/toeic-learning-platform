import { useState, useRef, useEffect, FormEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import {
  getAdminVocabularyDeckDetail,
  getAdminVocabularyDeckAudit,
  removeAdminVocabularyDeck,
  restoreAdminVocabularyDeck,
} from '@/api/vocabulary';
import { formatVocabularyError } from '@/features/teacher/vocabulary/vocabularyErrors';
import { AdminRemovalReasonCode, AdminRestoreAs } from '@/types/vocabulary';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Select } from '@/components/atoms/Select';
import {
  ArrowLeft,
  AlertCircle,
  RefreshCw,
  ShieldAlert,
  RotateCcw,
  History,
  BookOpen,
} from 'lucide-react';

const REMOVAL_REASONS: { value: AdminRemovalReasonCode; label: string }[] = [
  { value: 'COPYRIGHT', label: 'Vi phạm bản quyền (COPYRIGHT)' },
  { value: 'INAPPROPRIATE', label: 'Nội dung không phù hợp (INAPPROPRIATE)' },
  { value: 'SPAM', label: 'Spam / Quảng cáo (SPAM)' },
  { value: 'INACCURATE', label: 'Nội dung sai lệch (INACCURATE)' },
  { value: 'OTHER', label: 'Lý do khác (OTHER)' },
];

const MAX_NOTE_LENGTH = 500;

function formatDate(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString('vi-VN', {
    dateStyle: 'short',
    timeStyle: 'short',
  });
}

function getStatusBadgeVariant(
  status?: string
): 'success' | 'warning' | 'destructive' | 'secondary' {
  if (status === 'ACTIVE') return 'success';
  if (status === 'ARCHIVED') return 'warning';
  if (status === 'REMOVED') return 'destructive';
  return 'secondary';
}

export function AdminVocabularyDetailPage() {
  const { deckId } = useParams<{ deckId: string }>();
  const queryClient = useQueryClient();

  const [removeOpen, setRemoveOpen] = useState(false);
  const [restoreOpen, setRestoreOpen] = useState(false);

  // Remove form state
  const [reasonCode, setReasonCode] = useState<AdminRemovalReasonCode | ''>('');
  const [removeNote, setRemoveNote] = useState('');
  const [removeFormError, setRemoveFormError] = useState<string | null>(null);

  // Restore form state (NO default for restoreAs!)
  const [restoreAs, setRestoreAs] = useState<AdminRestoreAs | ''>('');
  const [restoreNote, setRestoreNote] = useState('');
  const [restoreFormError, setRestoreFormError] = useState<string | null>(null);

  // Banner error for mutations (including 409 STALE_VERSION)
  const [actionError, setActionError] = useState<{
    message: string;
    isStaleVersion: boolean;
    isUnauthorized: boolean;
  } | null>(null);
  const [restoredPrivateMessage, setRestoredPrivateMessage] = useState<
    string | null
  >(null);

  const submitLockRef = useRef(false);

  const detailQuery = useQuery({
    queryKey: ['admin-vocabulary-deck-detail', deckId],
    queryFn: () => getAdminVocabularyDeckDetail(deckId!),
    enabled: Boolean(deckId),
  });

  const auditQuery = useQuery({
    queryKey: ['admin-vocabulary-deck-audit', deckId],
    queryFn: () => getAdminVocabularyDeckAudit(deckId!),
    enabled: Boolean(deckId),
  });

  // Close dialogs on Escape key
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setRemoveOpen(false);
        setRestoreOpen(false);
      }
    };
    if (removeOpen || restoreOpen) {
      window.addEventListener('keydown', handleKeyDown);
      return () => window.removeEventListener('keydown', handleKeyDown);
    }
  }, [removeOpen, restoreOpen]);

  const invalidateAndRefetch = async () => {
    await Promise.all([
      queryClient.invalidateQueries({
        queryKey: ['admin-vocabulary-deck-detail', deckId],
      }),
      queryClient.invalidateQueries({
        queryKey: ['admin-vocabulary-deck-audit', deckId],
      }),
      queryClient.invalidateQueries({
        queryKey: ['admin-vocabulary-decks'],
      }),
    ]);
  };

  const removeMutation = useMutation({
    mutationFn: (vars: {
      version: number;
      reasonCode: AdminRemovalReasonCode;
      note: string;
    }) =>
      removeAdminVocabularyDeck(deckId!, vars.version, {
        reasonCode: vars.reasonCode,
        note: vars.note,
      }),
    onSuccess: async () => {
      setRemoveOpen(false);
      setActionError(null);
      await invalidateAndRefetch();
    },
    onError: async (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isStaleVersion) {
        setRemoveOpen(false);
        await invalidateAndRefetch();
      }
      setActionError({
        message: formatted.message,
        isStaleVersion: formatted.isStaleVersion,
        isUnauthorized: formatted.isUnauthorized,
      });
    },
    onSettled: () => {
      submitLockRef.current = false;
    },
  });

  const restoreMutation = useMutation({
    mutationFn: (vars: {
      version: number;
      restoreAs: AdminRestoreAs;
      note?: string;
    }) =>
      restoreAdminVocabularyDeck(deckId!, vars.version, {
        restoreAs: vars.restoreAs,
        note: vars.note || undefined,
      }),
    onSuccess: async (_data, vars) => {
      setRestoreOpen(false);
      setActionError(null);
      if (vars.restoreAs === 'PRIVATE') {
        setRestoredPrivateMessage(
          'Đã khôi phục ở chế độ riêng tư; bộ từ không còn thuộc phạm vi kiểm duyệt.'
        );
        await queryClient.invalidateQueries({
          queryKey: ['admin-vocabulary-decks'],
        });
        return;
      }
      await invalidateAndRefetch();
    },
    onError: async (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isStaleVersion) {
        setRestoreOpen(false);
        await invalidateAndRefetch();
      }
      setActionError({
        message: formatted.message,
        isStaleVersion: formatted.isStaleVersion,
        isUnauthorized: formatted.isUnauthorized,
      });
    },
    onSettled: () => {
      submitLockRef.current = false;
    },
  });

  const openRemoveDialog = () => {
    setReasonCode('');
    setRemoveNote('');
    setRemoveFormError(null);
    setActionError(null);
    setRemoveOpen(true);
  };

  const openRestoreDialog = () => {
    setRestoreAs('');
    setRestoreNote('');
    setRestoreFormError(null);
    setActionError(null);
    setRestoreOpen(true);
  };

  const handleRemoveSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (submitLockRef.current || removeMutation.isPending) return;

    if (!reasonCode) {
      setRemoveFormError('Vui lòng chọn lý do gỡ bộ từ vựng.');
      return;
    }
    const trimmedNote = removeNote.trim();
    if (!trimmedNote) {
      setRemoveFormError('Vui lòng nhập ghi chú lý do gỡ.');
      return;
    }
    if (trimmedNote.length > MAX_NOTE_LENGTH) {
      setRemoveFormError(`Ghi chú tối đa ${MAX_NOTE_LENGTH} ký tự.`);
      return;
    }

    const version = detailQuery.data?.deck.version;
    if (version === undefined) return;

    setRemoveFormError(null);
    submitLockRef.current = true;
    removeMutation.mutate({
      version,
      reasonCode,
      note: trimmedNote,
    });
  };

  const handleRestoreSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (submitLockRef.current || restoreMutation.isPending) return;

    if (!restoreAs) {
      setRestoreFormError(
        'Vui lòng chọn trạng thái hiển thị khi khôi phục (Công khai hoặc Riêng tư).'
      );
      return;
    }
    const trimmedNote = restoreNote.trim();
    if (trimmedNote.length > MAX_NOTE_LENGTH) {
      setRestoreFormError(`Ghi chú tối đa ${MAX_NOTE_LENGTH} ký tự.`);
      return;
    }

    const version = detailQuery.data?.deck.version;
    if (version === undefined) return;

    setRestoreFormError(null);
    submitLockRef.current = true;
    restoreMutation.mutate({
      version,
      restoreAs,
      note: trimmedNote || undefined,
    });
  };

  if (restoredPrivateMessage) {
    return (
      <Card className="p-6 space-y-4">
        <div
          role="status"
          aria-live="polite"
          className="text-sm font-semibold text-foreground"
        >
          {restoredPrivateMessage}
        </div>
        <Link to="/admin/vocabulary">
          <Button size="sm" variant="outline" className="gap-1.5">
            <ArrowLeft className="h-4 w-4" />
            <span>Quay lại danh sách kiểm duyệt</span>
          </Button>
        </Link>
      </Card>
    );
  }

  if (detailQuery.isLoading) {
    return (
      <Card className="p-8 text-center text-sm text-ink-muted">
        Đang tải chi tiết bộ từ vựng...
      </Card>
    );
  }

  if (detailQuery.error) {
    const formatted = formatVocabularyError(detailQuery.error);
    return (
      <Card className="p-6 border-danger/30 bg-danger/5 space-y-3">
        <div
          role="alert"
          aria-live="polite"
          className="flex items-start gap-2 text-danger"
        >
          <AlertCircle className="h-5 w-5 shrink-0 mt-0.5" />
          <div>
            <p className="font-bold text-sm">Không thể tải bộ từ vựng</p>
            <p className="text-sm">{formatted.message}</p>
          </div>
        </div>
        <div className="flex gap-2">
          <Link to="/admin/vocabulary">
            <Button size="sm" variant="outline">
              Quay lại danh sách
            </Button>
          </Link>
          {formatted.isUnauthorized && (
            <Link to="/login">
              <Button size="sm" variant="outline">
                Đăng nhập lại
              </Button>
            </Link>
          )}
          <Button
            size="sm"
            variant="outline"
            onClick={() => detailQuery.refetch()}
          >
            Thử lại
          </Button>
        </div>
      </Card>
    );
  }

  const deck = detailQuery.data?.deck;
  const cards = detailQuery.data?.cards ?? [];

  if (!deck) {
    return (
      <Card className="p-8 text-center text-sm text-ink-muted">
        Không tìm thấy dữ liệu bộ từ vựng.
      </Card>
    );
  }

  const isSystemDeck = deck.ownerType === 'SYSTEM';
  const canRemove =
    (deck.status === 'ACTIVE' || deck.status === 'ARCHIVED') &&
    (deck.visibility === 'PUBLIC' || isSystemDeck);
  const canRestore = deck.status === 'REMOVED';

  const auditError = auditQuery.error
    ? formatVocabularyError(auditQuery.error)
    : null;
  const auditItems = auditQuery.data ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <Link
          to="/admin/vocabulary"
          className="inline-flex items-center gap-1.5 text-sm font-semibold text-primary hover:underline"
        >
          <ArrowLeft className="h-4 w-4" />
          <span>Quay lại danh sách kiểm duyệt</span>
        </Link>

        <div className="flex flex-wrap items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            onClick={() => invalidateAndRefetch()}
            disabled={detailQuery.isFetching || auditQuery.isFetching}
            className="gap-1.5"
          >
            <RefreshCw
              className={`h-4 w-4 ${detailQuery.isFetching ? 'animate-spin' : ''}`}
            />
            <span>Tải lại</span>
          </Button>

          {canRemove && (
            <Button
              variant="destructive"
              size="sm"
              onClick={openRemoveDialog}
              className="gap-1.5"
            >
              <ShieldAlert className="h-4 w-4" />
              <span>Gỡ bộ từ</span>
            </Button>
          )}

          {canRestore && (
            <Button
              variant="primary"
              size="sm"
              onClick={openRestoreDialog}
              className="gap-1.5"
            >
              <RotateCcw className="h-4 w-4" />
              <span>Khôi phục</span>
            </Button>
          )}
        </div>
      </div>

      {actionError && (
        <div
          role="alert"
          aria-live="polite"
          className="rounded-md border border-danger/30 bg-danger/10 p-4 text-sm text-danger flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="h-5 w-5 shrink-0 mt-0.5" />
            <span>{actionError.message}</span>
          </div>
          <div className="flex gap-2">
            {actionError.isStaleVersion && (
              <Button
                size="sm"
                variant="outline"
                onClick={() => {
                  setActionError(null);
                  invalidateAndRefetch();
                }}
              >
                Tải lại
              </Button>
            )}
            {actionError.isUnauthorized && (
              <Link to="/login">
                <Button size="sm" variant="outline">
                  Đăng nhập lại
                </Button>
              </Link>
            )}
          </div>
        </div>
      )}

      {/* Metadata */}
      <Card className="p-6 space-y-4">
        <div className="flex flex-col gap-2 sm:flex-row sm:items-start sm:justify-between">
          <div className="space-y-1">
            <h1 className="text-2xl font-bold text-foreground">{deck.title}</h1>
            <p className="text-sm text-ink-muted">
              {deck.description || 'Không có mô tả.'}
            </p>
          </div>
          <div className="flex flex-wrap gap-2">
            <Badge variant={getStatusBadgeVariant(deck.status)}>
              {deck.status}
            </Badge>
            <Badge variant="secondary">{deck.visibility}</Badge>
            <Badge variant="secondary">
              {isSystemDeck ? 'Hệ thống' : 'Người dùng'}
            </Badge>
          </div>
        </div>

        <div className="grid grid-cols-2 gap-4 border-t border-border pt-4 text-xs sm:grid-cols-4">
          <div>
            <span className="block text-ink-muted">Danh mục</span>
            <span className="font-semibold text-foreground">{deck.category}</span>
          </div>
          <div>
            <span className="block text-ink-muted">Trình độ CEFR</span>
            <span className="font-semibold text-foreground">{deck.cefrLevel}</span>
          </div>
          <div>
            <span className="block text-ink-muted">Giấy phép</span>
            <span className="font-semibold text-foreground">
              {deck.license || '—'}
            </span>
          </div>
          <div>
            <span className="block text-ink-muted">Phiên bản (Version)</span>
            <span className="font-mono font-semibold text-foreground">
              v{deck.version ?? 0}
            </span>
          </div>
        </div>
      </Card>

      {/* Danh sách thẻ (chỉ đọc) */}
      <Card className="p-6 space-y-4">
        <div className="flex items-center gap-2">
          <BookOpen className="h-5 w-5 text-primary" />
          <h2 className="text-lg font-bold text-foreground">
            Nội dung thẻ ({cards.length})
          </h2>
        </div>

        {cards.length === 0 ? (
          <p className="text-sm text-ink-muted">
            Bộ từ vựng này chưa có thẻ nào.
          </p>
        ) : (
          <div className="divide-y divide-border">
            {cards.map((card) => (
              <div key={card.cardId} className="py-3 space-y-1">
                <div className="flex flex-wrap items-baseline gap-2">
                  <span className="text-xs font-mono text-ink-muted">
                    #{card.position}
                  </span>
                  <span className="font-bold text-foreground">
                    {card.englishWord}
                  </span>
                  {card.ipa && (
                    <span className="text-xs text-ink-muted">{card.ipa}</span>
                  )}
                  {card.partOfSpeech && (
                    <Badge variant="secondary">{card.partOfSpeech}</Badge>
                  )}
                </div>
                <p className="text-sm text-foreground">
                  {card.vietnameseMeaning}
                </p>
                {card.exampleSentenceEn && (
                  <p className="text-xs text-ink-muted">
                    Ví dụ: {card.exampleSentenceEn}
                    {card.exampleSentenceVi ? ` — ${card.exampleSentenceVi}` : ''}
                  </p>
                )}
              </div>
            ))}
          </div>
        )}
      </Card>

      {/* Lịch sử kiểm duyệt (Audit) */}
      <Card className="p-6 space-y-4">
        <div className="flex items-center gap-2">
          <History className="h-5 w-5 text-primary" />
          <h2 className="text-lg font-bold text-foreground">
            Lịch sử kiểm duyệt (Audit)
          </h2>
        </div>

        {auditQuery.isLoading ? (
          <p className="text-sm text-ink-muted">Đang tải lịch sử audit...</p>
        ) : auditError ? (
          <div
            role="alert"
            aria-live="polite"
            className="text-sm text-danger"
          >
            {auditError.message}
          </div>
        ) : auditItems.length === 0 ? (
          <p className="text-sm text-ink-muted">Chưa có bản ghi audit nào.</p>
        ) : (
          <div className="divide-y divide-border text-sm">
            {auditItems.map((entry) => (
              <div key={entry.auditId} className="py-3 space-y-1">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <Badge variant="secondary">{entry.action}</Badge>
                    <span className="text-xs font-semibold text-foreground">
                      {entry.actorRole || 'SYSTEM'}
                    </span>
                    {entry.actorId && (
                      <span className="text-xs font-mono text-ink-muted">
                        ({entry.actorId.slice(0, 8)}…)
                      </span>
                    )}
                  </div>
                  <span className="text-xs text-ink-muted">
                    {formatDate(entry.at)}
                  </span>
                </div>
                <p className="text-xs text-ink-muted">
                  Trạng thái: {entry.fromStatus || '—'}/{entry.fromVisibility || '—'}{' '}
                  → {entry.toStatus || '—'}/{entry.toVisibility || '—'}
                </p>
                {entry.reasonCode && (
                  <p className="text-xs font-semibold text-danger">
                    Lý do: {entry.reasonCode}
                  </p>
                )}
                {entry.note && (
                  <p className="text-xs text-foreground">Ghi chú: {entry.note}</p>
                )}
              </div>
            ))}
          </div>
        )}
      </Card>

      {/* Dialog Gỡ bộ từ */}
      {removeOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="remove-dialog-title"
        >
          <Card className="w-full max-w-md p-6 space-y-4">
            <h2
              id="remove-dialog-title"
              className="text-lg font-bold text-foreground"
            >
              Gỡ bộ từ vựng
            </h2>
            <p className="text-xs text-ink-muted">
              Bộ từ vựng sẽ chuyển sang trạng thái REMOVED và không còn hiển thị
              cho người học.
            </p>

            <form onSubmit={handleRemoveSubmit} className="space-y-4">
              <div className="space-y-1">
                <label
                  htmlFor="remove-reason-code"
                  className="block text-xs font-semibold text-foreground"
                >
                  Lý do gỡ <span className="text-danger">*</span>
                </label>
                <Select
                  id="remove-reason-code"
                  value={reasonCode}
                  onChange={(e) =>
                    setReasonCode(e.target.value as AdminRemovalReasonCode | '')
                  }
                >
                  <option value="">-- Chọn lý do --</option>
                  {REMOVAL_REASONS.map((r) => (
                    <option key={r.value} value={r.value}>
                      {r.label}
                    </option>
                  ))}
                </Select>
              </div>

              <div className="space-y-1">
                <label
                  htmlFor="remove-note"
                  className="block text-xs font-semibold text-foreground"
                >
                  Ghi chú chi tiết <span className="text-danger">*</span>
                </label>
                <textarea
                  id="remove-note"
                  rows={3}
                  maxLength={MAX_NOTE_LENGTH}
                  value={removeNote}
                  onChange={(e) => setRemoveNote(e.target.value)}
                  placeholder="Nhập lý do cụ thể..."
                  className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary"
                />
                <span className="block text-right text-[11px] text-ink-muted">
                  {removeNote.length}/{MAX_NOTE_LENGTH}
                </span>
              </div>

              {removeFormError && (
                <p
                  role="alert"
                  aria-live="polite"
                  className="text-xs font-medium text-danger"
                >
                  {removeFormError}
                </p>
              )}

              <div className="flex justify-end gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => setRemoveOpen(false)}
                  disabled={removeMutation.isPending}
                >
                  Hủy
                </Button>
                <Button
                  type="submit"
                  variant="destructive"
                  size="sm"
                  disabled={removeMutation.isPending}
                >
                  {removeMutation.isPending ? 'Đang xử lý...' : 'Xác nhận gỡ'}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      )}

      {/* Dialog Khôi phục bộ từ */}
      {restoreOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="restore-dialog-title"
        >
          <Card className="w-full max-w-md p-6 space-y-4">
            <h2
              id="restore-dialog-title"
              className="text-lg font-bold text-foreground"
            >
              Khôi phục bộ từ vựng
            </h2>

            <form onSubmit={handleRestoreSubmit} className="space-y-4">
              <div className="space-y-2">
                <span className="block text-xs font-semibold text-foreground">
                  Khôi phục dưới dạng <span className="text-danger">*</span>
                </span>

                <label className="flex items-center gap-2 text-sm cursor-pointer">
                  <input
                    type="radio"
                    name="restoreAs"
                    value="PUBLIC"
                    checked={restoreAs === 'PUBLIC'}
                    onChange={() => setRestoreAs('PUBLIC')}
                  />
                  <span>Công khai (PUBLIC)</span>
                </label>

                {!isSystemDeck && (
                  <label className="flex items-center gap-2 text-sm cursor-pointer">
                    <input
                      type="radio"
                      name="restoreAs"
                      value="PRIVATE"
                      checked={restoreAs === 'PRIVATE'}
                      onChange={() => setRestoreAs('PRIVATE')}
                    />
                    <span>Riêng tư (PRIVATE)</span>
                  </label>
                )}

                {isSystemDeck && (
                  <p className="text-xs text-ink-muted">
                    Bộ từ vựng hệ thống chỉ có thể khôi phục ở chế độ Công khai
                    (PUBLIC).
                  </p>
                )}
              </div>

              <div className="space-y-1">
                <label
                  htmlFor="restore-note"
                  className="block text-xs font-semibold text-foreground"
                >
                  Ghi chú (tùy chọn)
                </label>
                <textarea
                  id="restore-note"
                  rows={3}
                  maxLength={MAX_NOTE_LENGTH}
                  value={restoreNote}
                  onChange={(e) => setRestoreNote(e.target.value)}
                  placeholder="Nhập ghi chú khôi phục (nếu có)..."
                  className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-primary"
                />
              </div>

              {restoreFormError && (
                <p
                  role="alert"
                  aria-live="polite"
                  className="text-xs font-medium text-danger"
                >
                  {restoreFormError}
                </p>
              )}

              <div className="flex justify-end gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => setRestoreOpen(false)}
                  disabled={restoreMutation.isPending}
                >
                  Hủy
                </Button>
                <Button
                  type="submit"
                  variant="primary"
                  size="sm"
                  disabled={restoreMutation.isPending}
                >
                  {restoreMutation.isPending
                    ? 'Đang xử lý...'
                    : 'Xác nhận khôi phục'}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      )}
    </div>
  );
}
