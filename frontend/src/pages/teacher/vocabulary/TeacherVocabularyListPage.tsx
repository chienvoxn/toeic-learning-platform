import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  deleteVocabularyDeck,
  getMyVocabularyDecks,
  transitionVocabularyDeck,
} from '@/api/vocabulary';
import { DeckStatus, DeckSummaryView } from '@/types/vocabulary';
import { formatVocabularyError } from '@/features/teacher/vocabulary/vocabularyErrors';
import { Button } from '@/components/atoms/Button';
import { Badge } from '@/components/atoms/Badge';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import {
  AlertCircle,
  Archive,
  ArchiveRestore,
  BookOpen,
  Edit3,
  Plus,
  RotateCcw,
  Trash2,
} from 'lucide-react';

type TabStatus = 'ACTIVE' | 'ARCHIVED' | 'DELETED';

const TABS: Array<{ status: TabStatus; label: string }> = [
  { status: 'ACTIVE', label: 'Đang hoạt động' },
  { status: 'ARCHIVED', label: 'Đã lưu trữ' },
  { status: 'DELETED', label: 'Thùng rác (30 ngày)' },
];

export function TeacherVocabularyListPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [activeTab, setActiveTab] = useState<TabStatus>('ACTIVE');
  const [actionError, setActionError] = useState<string | null>(null);
  const [confirmDeleteDeck, setConfirmDeleteDeck] = useState<DeckSummaryView | null>(null);
  const actionLockRef = useRef(false);

  const decksQuery = useQuery({
    queryKey: ['teacher', 'vocabulary', 'mine', activeTab],
    queryFn: () => getMyVocabularyDecks(activeTab as DeckStatus),
  });

  const invalidateList = () => {
    queryClient.invalidateQueries({ queryKey: ['teacher', 'vocabulary', 'mine'] });
  };

  const transitionMutation = useMutation({
    mutationFn: ({
      deckId,
      version,
      action,
    }: {
      deckId: string;
      version: number;
      action: 'archive' | 'unarchive' | 'restore';
    }) => transitionVocabularyDeck(deckId, version, action),
    onSuccess: () => {
      setActionError(null);
      invalidateList();
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      setActionError(formatted.message);
      invalidateList();
    },
    onSettled: () => {
      actionLockRef.current = false;
    },
  });

  const deleteMutation = useMutation({
    mutationFn: ({ deckId, version }: { deckId: string; version: number }) =>
      deleteVocabularyDeck(deckId, version),
    onSuccess: () => {
      setActionError(null);
      setConfirmDeleteDeck(null);
      invalidateList();
    },
    onError: (err) => {
      const formatted = formatVocabularyError(err);
      if (formatted.isUnauthorized) {
        navigate('/login');
        return;
      }
      setConfirmDeleteDeck(null);
      setActionError(formatted.message);
      invalidateList();
    },
    onSettled: () => {
      actionLockRef.current = false;
    },
  });

  const handleTransition = (
    deck: DeckSummaryView,
    action: 'archive' | 'unarchive' | 'restore'
  ) => {
    if (actionLockRef.current || transitionMutation.isPending) return;
    actionLockRef.current = true;
    transitionMutation.mutate({
      deckId: deck.deckId,
      version: deck.version ?? 0,
      action,
    });
  };

  const handleConfirmDelete = () => {
    if (!confirmDeleteDeck || actionLockRef.current || deleteMutation.isPending) return;
    actionLockRef.current = true;
    deleteMutation.mutate({
      deckId: confirmDeleteDeck.deckId,
      version: confirmDeleteDeck.version ?? 0,
    });
  };

  const queryError = decksQuery.error ? formatVocabularyError(decksQuery.error) : null;

  useEffect(() => {
    if (queryError?.isUnauthorized) {
      navigate('/login');
    }
  }, [queryError?.isUnauthorized, navigate]);

  const decks = decksQuery.data ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h1 className="text-2xl font-bold text-foreground">Bộ từ vựng của tôi</h1>
          <p className="text-sm text-ink-muted">
            Quản lý bộ thẻ từ vựng TOEIC cá nhân, xuất bản lên thư viện và theo dõi hạn mức.
          </p>
        </div>
        <Button type="button" onClick={() => navigate('/teacher/vocabulary/new')}>
          <Plus className="mr-2 h-4 w-4" /> Tạo bộ từ vựng
        </Button>
      </div>

      <div
        role="tablist"
        aria-label="Trạng thái bộ từ vựng"
        className="flex flex-wrap gap-2 border-b border-border pb-3"
      >
        {TABS.map((tab) => {
          const isSelected = activeTab === tab.status;
          return (
            <button
              key={tab.status}
              type="button"
              role="tab"
              aria-selected={isSelected}
              onClick={() => {
                setActionError(null);
                setActiveTab(tab.status);
              }}
              className={`rounded-md px-4 py-2 text-sm font-semibold transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring ${
                isSelected
                  ? 'bg-primary text-primary-foreground'
                  : 'bg-surface text-ink-muted hover:bg-background hover:text-foreground border border-border'
              }`}
            >
              {tab.label}
            </button>
          );
        })}
      </div>

      {actionError && (
        <div
          role="alert"
          aria-live="assertive"
          className="flex items-start gap-2 rounded-md border border-destructive/40 bg-destructive/10 p-3 text-sm text-destructive"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
          <span>{actionError}</span>
        </div>
      )}

      {decksQuery.isLoading && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3" aria-busy="true">
          {[1, 2, 3].map((i) => (
            <div
              key={i}
              className="h-44 animate-pulse rounded-lg border border-border bg-surface p-4"
            />
          ))}
        </div>
      )}

      {queryError && !queryError.isUnauthorized && (
        <Card className="border-destructive/40">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-8 text-center">
            <AlertCircle className="h-8 w-8 text-destructive" />
            <p className="text-sm text-destructive">{queryError.message}</p>
            <Button variant="outline" size="sm" onClick={() => decksQuery.refetch()}>
              Thử lại
            </Button>
          </CardContent>
        </Card>
      )}

      {!decksQuery.isLoading && !queryError && decks.length === 0 && (
        <Card>
          <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
            <BookOpen className="h-10 w-10 text-ink-muted" />
            <p className="text-base font-semibold text-foreground">
              Chưa có bộ từ vựng nào trong mục này
            </p>
            <p className="text-sm text-ink-muted">
              {activeTab === 'ACTIVE'
                ? 'Hãy tạo bộ từ vựng đầu tiên để bắt đầu biên soạn thẻ.'
                : activeTab === 'ARCHIVED'
                  ? 'Các bộ từ vựng bạn lưu trữ sẽ hiển thị tại đây.'
                  : 'Các bộ từ vựng đã xóa mềm được giữ trong 30 ngày trước khi hết hạn khôi phục.'}
            </p>
            {activeTab === 'ACTIVE' && (
              <Button type="button" size="sm" onClick={() => navigate('/teacher/vocabulary/new')}>
                <Plus className="mr-1.5 h-4 w-4" /> Tạo bộ từ vựng
              </Button>
            )}
          </CardContent>
        </Card>
      )}

      {!decksQuery.isLoading && !queryError && decks.length > 0 && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3">
          {decks.map((deck) => {
            const isRemoved = deck.status === 'REMOVED';
            return (
              <Card key={deck.deckId} className="flex flex-col justify-between">
                <CardHeader className="pb-3">
                  <div className="flex flex-wrap items-center gap-2 mb-2">
                    <Badge
                      variant={deck.visibility === 'PUBLIC' ? 'default' : 'secondary'}
                    >
                      {deck.visibility ?? 'PRIVATE'}
                    </Badge>
                    {deck.license && (
                      <Badge variant="outline">{deck.license}</Badge>
                    )}
                    {isRemoved && (
                      <Badge variant="destructive">REMOVED</Badge>
                    )}
                  </div>
                  <CardTitle className="text-lg leading-snug">
                    <Link
                      to={`/teacher/vocabulary/${deck.deckId}`}
                      className="hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded"
                    >
                      {deck.title}
                    </Link>
                  </CardTitle>
                  <p className="text-xs text-ink-muted line-clamp-2">
                    {deck.description || 'Chưa có mô tả'}
                  </p>
                </CardHeader>

                <CardContent className="space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
                    <span>{deck.category} · {deck.cefrLevel}</span>
                    <span className="font-semibold text-foreground">
                      {deck.totalCards} thẻ
                    </span>
                  </div>

                  {isRemoved && (
                    <div className="rounded-md border border-destructive/30 bg-destructive/10 p-2.5 text-xs text-destructive">
                      Bộ đã bị gỡ bởi quản trị viên
                      {deck.removedReasonCode ? ` (${deck.removedReasonCode})` : ''}. Chỉ đọc.
                    </div>
                  )}

                  <div className="flex flex-wrap gap-2 pt-1">
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => navigate(`/teacher/vocabulary/${deck.deckId}`)}
                    >
                      <Edit3 className="mr-1.5 h-3.5 w-3.5" />
                      {isRemoved ? 'Xem chi tiết' : 'Quản lý'}
                    </Button>

                    {!isRemoved && activeTab === 'ACTIVE' && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={transitionMutation.isPending}
                        onClick={() => handleTransition(deck, 'archive')}
                      >
                        <Archive className="mr-1.5 h-3.5 w-3.5" /> Lưu trữ
                      </Button>
                    )}

                    {!isRemoved && activeTab === 'ARCHIVED' && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={transitionMutation.isPending}
                        onClick={() => handleTransition(deck, 'unarchive')}
                      >
                        <ArchiveRestore className="mr-1.5 h-3.5 w-3.5" /> Bỏ lưu trữ
                      </Button>
                    )}

                    {!isRemoved && (activeTab === 'ACTIVE' || activeTab === 'ARCHIVED') && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={deleteMutation.isPending}
                        onClick={() => setConfirmDeleteDeck(deck)}
                        className="text-destructive hover:bg-destructive/10"
                      >
                        <Trash2 className="mr-1.5 h-3.5 w-3.5" /> Xóa
                      </Button>
                    )}

                    {!isRemoved && activeTab === 'DELETED' && (
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={transitionMutation.isPending}
                        onClick={() => handleTransition(deck, 'restore')}
                      >
                        <RotateCcw className="mr-1.5 h-3.5 w-3.5" /> Khôi phục
                      </Button>
                    )}
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}

      {confirmDeleteDeck && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
          role="dialog"
          aria-modal="true"
          aria-labelledby="confirm-delete-deck-title"
        >
          <div className="w-full max-w-md rounded-lg border border-border bg-surface p-6 shadow-xl space-y-4">
            <h2 id="confirm-delete-deck-title" className="text-lg font-bold text-foreground">
              Xác nhận xóa mềm bộ từ vựng
            </h2>
            <p className="text-sm text-ink-muted">
              Bộ từ vựng <strong className="text-foreground">{confirmDeleteDeck.title}</strong> sẽ được chuyển vào thùng rác và có thể khôi phục trong vòng 30 ngày.
            </p>
            <div className="flex justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                onClick={() => setConfirmDeleteDeck(null)}
                disabled={deleteMutation.isPending}
              >
                Hủy
              </Button>
              <Button
                type="button"
                variant="destructive"
                onClick={handleConfirmDelete}
                disabled={deleteMutation.isPending}
              >
                {deleteMutation.isPending ? 'Đang xóa...' : 'Xác nhận xóa'}
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
