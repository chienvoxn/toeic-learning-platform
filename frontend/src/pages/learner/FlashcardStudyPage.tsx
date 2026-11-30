import { useState, useEffect, useLayoutEffect, useRef, useCallback } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { getStudyQueue, submitReview } from '@/api/vocabulary';
import {
  StudyCardView,
  StudyQueueView,
  ReviewRating,
  SubmitReviewResponse,
  CardLearningState,
} from '@/types/vocabulary';
import { useAuth } from '@/features/auth/AuthContext';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Progress } from '@/components/atoms/Progress';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { EmptyState } from '@/components/molecules/EmptyState';
import {
  ArrowLeft,
  RotateCw,
  CheckCircle2,
  Lightbulb,
  BrainCircuit,
  Eye,
} from 'lucide-react';

interface PendingSubmission {
  readonly requestId: string;
  readonly cardId: string;
  readonly rating: ReviewRating;
  readonly expectedVersion: number;
}

interface ConfirmedReviewRecord {
  cardId: string;
  rating: ReviewRating;
  idempotentReplay: boolean;
  dueAt: string;
}

function formatStateBadge(state: CardLearningState) {
  switch (state) {
    case 'NEW':
      return <Badge variant="outline">Mới</Badge>;
    case 'LEARNING':
      return <Badge variant="warning">Đang học</Badge>;
    case 'REVIEW':
      return <Badge variant="default">Ôn tập</Badge>;
    case 'RELEARNING':
      return <Badge variant="destructive">Học lại</Badge>;
    default:
      return <Badge variant="outline">{state}</Badge>;
  }
}

function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

export function FlashcardStudyPage() {
  const [searchParams] = useSearchParams();
  const deckId = searchParams.get('deckId') || undefined;
  const navigate = useNavigate();
  const { user } = useAuth();
  const queryClient = useQueryClient();

  // 1. Fetch study queue
  const {
    data: queueData,
    fetchStatus: queueFetchStatus,
    isSuccess: isQueueSuccess,
    isError: isQueueError,
    refetch: refetchQueue,
  } = useQuery<StudyQueueView>({
    queryKey: ['vocabulary-study-queue', user?.userId, deckId],
    queryFn: () => getStudyQueue(deckId, 20),
    staleTime: 0,
    refetchOnMount: 'always',
    gcTime: 1000 * 60 * 5,
  });

  // 2. Frozen batch state (prevents background refetches from mutating active session)
  const [frozenCards, setFrozenCards] = useState<StudyCardView[] | null>(null);
  const [currentIndex, setCurrentIndex] = useState<number>(0);
  const [isRevealed, setIsRevealed] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [isRestartingQueue, setIsRestartingQueue] = useState<boolean>(false);
  const [confirmedReviews, setConfirmedReviews] = useState<ConfirmedReviewRecord[]>([]);

  // Network retry stability state
  const [pendingSubmission, setPendingSubmission] = useState<PendingSubmission | null>(null);
  const [conflictError, setConflictError] = useState<{ code: string; message: string } | null>(null);
  const [networkError, setNetworkError] = useState<string | null>(null);
  const [restartError, setRestartError] = useState<string | null>(null);

  const isSubmittingRef = useRef<boolean>(false);
  const isMountedRef = useRef<boolean>(true);
  const sessionGenerationRef = useRef<number>(0);

  useLayoutEffect(() => {
    isMountedRef.current = true;
    return () => {
      isMountedRef.current = false;
    };
  }, []);

  // Guard against stale state when changing deck or user
  useLayoutEffect(() => {
    sessionGenerationRef.current += 1;
    isSubmittingRef.current = false;
    setIsSubmitting(false);
    setFrozenCards(null);
    setCurrentIndex(0);
    setIsRevealed(false);
    setConfirmedReviews([]);
    setPendingSubmission(null);
    setConflictError(null);
    setNetworkError(null);
    setRestartError(null);
    setIsRestartingQueue(false);
  }, [user?.userId, deckId]);

  // Initialize frozen cards once queueData is received
  useEffect(() => {
    if (isQueueSuccess && queueFetchStatus === 'idle' && queueData && frozenCards === null && !isRestartingQueue && !restartError) {
      setFrozenCards(queueData.cards);
    }
  }, [isQueueSuccess, queueFetchStatus, queueData, frozenCards, isRestartingQueue, restartError]);

  const currentCard: StudyCardView | undefined = frozenCards ? frozenCards[currentIndex] : undefined;
  const isSessionFinished = Boolean(frozenCards && frozenCards.length > 0 && currentIndex >= frozenCards.length);
  const isRatingLocked = isSubmitting || isRestartingQueue || Boolean(conflictError);

  // Synchronous submission handler
  const handleRate = useCallback(
    async (rating: ReviewRating) => {
      if (!currentCard || !isRevealed || isSubmittingRef.current || conflictError) {
        return;
      }

      // Lock out alternative ratings while an unconfirmed review is pending retry
      if (pendingSubmission && pendingSubmission.rating !== rating) {
        return;
      }

      const submissionGen = sessionGenerationRef.current;
      const learnerId = user?.userId;
      setConflictError(null);
      setNetworkError(null);
      isSubmittingRef.current = true;
      setIsSubmitting(true);

      const payload: PendingSubmission = pendingSubmission ?? {
        requestId: generateUuid(),
        cardId: currentCard.cardId,
        rating,
        expectedVersion: currentCard.version,
      };

      setPendingSubmission(payload);

      try {
        const resp: SubmitReviewResponse = await submitReview(payload);

        for (const key of ['vocabulary-study-queue', 'vocabulary-progress', 'vocabulary-decks', 'vocabulary-history', 'vocabulary-deck-detail']) {
          void queryClient.invalidateQueries({ queryKey: [key, learnerId] });
        }

        // F-02: Protect against stale response from switched session/deck/account
        if (!isMountedRef.current || submissionGen !== sessionGenerationRef.current) return;

        // Record confirmed review
        setConfirmedReviews((prev) => [
          ...prev,
          {
            cardId: resp.cardId,
            rating: resp.rating,
            idempotentReplay: resp.idempotentReplay,
            dueAt: resp.dueAt,
          },
        ]);

        // Clear pending submission and advance to next card
        setPendingSubmission(null);
        setIsRevealed(false);
        setCurrentIndex((i) => i + 1);
      } catch (err: unknown) {
        // F-02: If session changed while request was in-flight, ignore late failure
        if (!isMountedRef.current || submissionGen !== sessionGenerationRef.current) return;

        const anyErr = err as {
          status?: number;
          details?: { code?: string; message?: string };
          data?: { code?: string; message?: string };
          message?: string;
        };
        const status = anyErr?.status;
        const errCode = anyErr?.details?.code || anyErr?.data?.code;
        const rawErrMsg = anyErr?.details?.message || anyErr?.data?.message || anyErr?.message || '';
        const isReviewConflict = errCode === 'STALE_VERSION' || errCode === 'CARD_NOT_DUE' || errCode === 'REQUEST_ID_PAYLOAD_MISMATCH';

        // F-04: API error classification
        if (isReviewConflict || (status === 409 && !pendingSubmission)) {
          let message = rawErrMsg;
          if (errCode === 'STALE_VERSION') {
            message = 'Thẻ đã được cập nhật từ phiên khác (STALE_VERSION). Vui lòng tải lại danh sách học.';
          } else if (errCode === 'CARD_NOT_DUE') {
            message = 'Thẻ này chưa đến hạn ôn tập (CARD_NOT_DUE). Bạn có thể luyện tập tự do trong chế độ Preview.';
          } else if (errCode === 'REQUEST_ID_PAYLOAD_MISMATCH') {
            message = 'Mã yêu cầu (requestId) đã được sử dụng với nội dung khác (REQUEST_ID_PAYLOAD_MISMATCH).';
          }
          setConflictError({
            code: errCode || 'CONFLICT',
            message: message || 'Xung đột dữ liệu thẻ học. Vui lòng thử lại.',
          });
          // Do not retain payload for retry on hard conflict
          setPendingSubmission(null);
        } else if (status === 400 || status === 401 || status === 403 || status === 404 || status === 409) {
          const message = status === 401
            ? 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.'
            : rawErrMsg || `Yêu cầu bị từ chối (${status}).`;
          if (pendingSubmission) {
            setNetworkError(`${message} Kết quả lần gửi trước chưa được xác nhận.`);
          } else {
            setConflictError({ code: status === 401 ? 'UNAUTHORIZED' : errCode || `HTTP_${status}`, message });
            setPendingSubmission(null);
          }
        } else if (status === 429) {
          // 429 Rate limit: preserve payload for exact retry when ready
          setNetworkError('Bạn đang gửi yêu cầu quá nhanh (429 Too Many Requests). Vui lòng chờ vài giây trước khi thử lại.');
        } else {
          // Network failure, timeout, 408, or 5xx: retain pendingSubmission for exact retry with the SAME requestId!
          const networkMsg = rawErrMsg
            ? `Lỗi mạng khi lưu kết quả ôn tập: ${rawErrMsg}`
            : 'Lỗi mạng khi lưu kết quả ôn tập. Vui lòng thử lại.';
          setNetworkError(networkMsg);
        }
      } finally {
        if (isMountedRef.current && submissionGen === sessionGenerationRef.current) {
          isSubmittingRef.current = false;
          setIsSubmitting(false);
        }
      }
    },
    [currentCard, isRevealed, pendingSubmission, conflictError, queryClient, user?.userId]
  );

  // Keyboard shortcut listener
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      // Ignore typing inside inputs, textareas, or with modifier keys
      if (
        e.target instanceof HTMLInputElement ||
        e.target instanceof HTMLTextAreaElement ||
        e.metaKey ||
        e.ctrlKey ||
        e.altKey ||
        e.repeat
      ) {
        return;
      }

      if (isSessionFinished || isSubmittingRef.current || !currentCard) {
        return;
      }

      // Space or Enter: Reveal front face
      if (e.key === ' ' || e.key === 'Enter') {
        if (!isRevealed) {
          e.preventDefault();
          setIsRevealed(true);
        }
        return;
      }

      // If network error occurred, only allow retrying the exact pending rating
      if (pendingSubmission && networkError) {
        const allowedKey = pendingSubmission.rating === 'AGAIN' ? '1'
          : pendingSubmission.rating === 'HARD' ? '2'
          : pendingSubmission.rating === 'GOOD' ? '3' : '4';
        if (e.key === allowedKey) {
          e.preventDefault();
          handleRate(pendingSubmission.rating);
        }
        return;
      }

      // 1, 2, 3, 4: Rate card (only active when card is revealed)
      if (isRevealed) {
        if (e.key === '1') {
          e.preventDefault();
          handleRate('AGAIN');
        } else if (e.key === '2') {
          e.preventDefault();
          handleRate('HARD');
        } else if (e.key === '3') {
          e.preventDefault();
          handleRate('GOOD');
        } else if (e.key === '4') {
          e.preventDefault();
          handleRate('EASY');
        }
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [isRevealed, isSessionFinished, currentCard, handleRate, pendingSubmission, networkError]);

  // Restart new study session
  const handleRestartSession = async () => {
    sessionGenerationRef.current += 1;
    const currentGen = sessionGenerationRef.current;
    setIsRestartingQueue(true);
    setRestartError(null);
    setFrozenCards(null);
    setCurrentIndex(0);
    setIsRevealed(false);
    setConfirmedReviews([]);
    setPendingSubmission(null);
    setConflictError(null);
    setNetworkError(null);

    try {
      const fresh = await refetchQueue();
      if (!isMountedRef.current || currentGen !== sessionGenerationRef.current) return;
      if (fresh.isError || !fresh.data) {
        setRestartError('Không thể tải lại danh sách thẻ cần học. Vui lòng thử lại.');
      } else {
        setFrozenCards(fresh.data.cards);
      }
    } catch {
      if (isMountedRef.current && currentGen === sessionGenerationRef.current) {
        setRestartError('Không thể kết nối máy chủ để tải đợt học mới.');
      }
    } finally {
      if (isMountedRef.current && currentGen === sessionGenerationRef.current) {
        setIsRestartingQueue(false);
      }
    }
  };

  // 1. Loading State
  if ((queueFetchStatus !== 'idle' || isRestartingQueue || (isQueueSuccess && !restartError)) && frozenCards === null) {
    return (
      <div className="max-w-2xl mx-auto py-12 space-y-6" data-testid="flashcard-study-loading">
        <SkeletonLoader className="h-10 w-48" />
        <SkeletonLoader className="h-96 w-full rounded-lg" />
      </div>
    );
  }

  // 2. Queue Load Error State (Initial load or restart failure)
  if ((isQueueError || restartError) && frozenCards === null) {
    return (
      <div className="max-w-2xl mx-auto py-12 space-y-6" data-testid="flashcard-study-error">
        <Alert type="error" title="Không thể tải danh sách thẻ cần học">
          {restartError || 'Đã xảy ra lỗi khi kết nối với máy chủ. Vui lòng thử lại.'}
        </Alert>
        <div className="flex gap-3">
          <Button variant="primary" onClick={handleRestartSession}>
            <RotateCw className="h-4 w-4 mr-2" /> Thử lại
          </Button>
          <Button variant="outline" onClick={() => navigate('/learner/vocabulary')}>
            Về thư viện từ vựng
          </Button>
        </div>
      </div>
    );
  }

  // 3. Empty Queue (No cards to study right now)
  if (frozenCards && frozenCards.length === 0) {
    return (
      <div className="max-w-2xl mx-auto py-12 space-y-6" data-testid="flashcard-study-empty">
        <Button variant="outline" size="sm" onClick={() => navigate('/learner/vocabulary')}>
          <ArrowLeft className="h-4 w-4 mr-2" /> Thư viện từ vựng
        </Button>
        <EmptyState
          title="Không có thẻ nào cần học lúc này"
          description="Bạn đã hoàn thành toàn bộ các thẻ đến hạn ôn tập trong danh mục này. Hãy quay lại khi đến lịch ôn kế tiếp hoặc chọn bộ đề khác."
          actionText="Về thư viện từ vựng"
          onAction={() => navigate('/learner/vocabulary')}
        />
        {deckId && (
          <div className="flex justify-center">
            <Button variant="outline" onClick={() => navigate(`/learner/vocabulary/preview/${deckId}`)}>
              <Eye className="h-4 w-4 mr-2" /> Luyện tập tự do bộ thẻ này
            </Button>
          </div>
        )}
      </div>
    );
  }

  // 4. Session Finished Summary State
  if (isSessionFinished && frozenCards) {
    const totalReviewed = confirmedReviews.length;
    const againCount = confirmedReviews.filter((r) => r.rating === 'AGAIN').length;
    const hardCount = confirmedReviews.filter((r) => r.rating === 'HARD').length;
    const goodCount = confirmedReviews.filter((r) => r.rating === 'GOOD').length;
    const easyCount = confirmedReviews.filter((r) => r.rating === 'EASY').length;

    // Self-assessed recall rate: (Good + Easy) / Total
    const recallRate = totalReviewed > 0
      ? Math.round(((goodCount + easyCount) / totalReviewed) * 100)
      : 0;

    // Find earliest next due date among confirmed reviews
    const dueDates = confirmedReviews
      .map((r) => new Date(r.dueAt).getTime())
      .filter((t) => !Number.isNaN(t));
    const earliestDueTimestamp = dueDates.length > 0 ? Math.min(...dueDates) : null;
    const earliestDueDateStr = earliestDueTimestamp
      ? new Date(earliestDueTimestamp).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' }) +
      ' · ' +
      new Date(earliestDueTimestamp).toLocaleDateString('vi-VN')
      : '—';

    return (
      <div className="max-w-2xl mx-auto py-8 space-y-6" data-testid="flashcard-study-summary">
        <Card className="p-8 bg-surface border-2 border-border shadow-hard space-y-6 text-center">
          <div className="inline-flex p-4 rounded-full bg-success/20 border-2 border-success text-success-dark mx-auto">
            <CheckCircle2 className="h-12 w-12" />
          </div>

          <div className="space-y-2">
            <h2 className="text-2xl sm:text-3xl font-black text-foreground">
              Hoàn thành phiên học!
            </h2>
            <p className="text-sm text-ink-muted max-w-md mx-auto">
              Bạn đã hoàn thành <strong className="text-foreground">{totalReviewed} thẻ</strong> từ vựng theo thuật toán lặp lại ngắt quãng SM-2.
            </p>
          </div>

          {/* Breakdown Grid */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 pt-4 border-t border-border">
            <div className="p-3 rounded-lg bg-background border border-border">
              <span className="block text-xs font-bold text-error uppercase">Again</span>
              <span className="text-2xl font-black text-foreground">{againCount}</span>
            </div>
            <div className="p-3 rounded-lg bg-background border border-border">
              <span className="block text-xs font-bold text-warning uppercase">Hard</span>
              <span className="text-2xl font-black text-foreground">{hardCount}</span>
            </div>
            <div className="p-3 rounded-lg bg-background border border-border">
              <span className="block text-xs font-bold text-primary-dark uppercase">Good</span>
              <span className="text-2xl font-black text-foreground">{goodCount}</span>
            </div>
            <div className="p-3 rounded-lg bg-background border border-border">
              <span className="block text-xs font-bold text-success-dark uppercase">Easy</span>
              <span className="text-2xl font-black text-foreground">{easyCount}</span>
            </div>
          </div>

          {/* Recall Rate & Next Due */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 text-left">
            <div className="p-4 rounded-lg bg-primary/10 border border-primary/30">
              <span className="text-xs font-bold text-ink-muted block">Tỷ lệ nhớ tự đánh giá</span>
              <span className="text-2xl font-black text-foreground">{recallRate}%</span>
              <p className="text-[11px] text-ink-muted mt-1">
                Tỷ lệ lượt tự đánh giá đạt Good hoặc Easy trong phiên này
              </p>
            </div>
            <div className="p-4 rounded-lg bg-secondary/10 border border-secondary/30">
              <span className="text-xs font-bold text-ink-muted block">Lịch ôn tập sớm nhất</span>
              <span className="text-lg font-bold text-foreground font-mono">{earliestDueDateStr}</span>
              <p className="text-[11px] text-ink-muted mt-1">
                Thuật toán đã lên lịch cho lần gặp tiếp theo
              </p>
            </div>
          </div>

          {/* Actions */}
          <div className="flex flex-col sm:flex-row gap-3 justify-center pt-4 border-t border-border">
            <Button variant="primary" size="lg" onClick={handleRestartSession} className="gap-2">
              <BrainCircuit className="h-5 w-5" /> Học tiếp batch 20 thẻ khác
            </Button>
            <Button variant="outline" size="lg" onClick={() => navigate('/learner/vocabulary')}>
              Quay về thư viện từ vựng
            </Button>
          </div>
        </Card>
      </div>
    );
  }

  if (!currentCard || !frozenCards) {
    return null;
  }

  const progressPercent = Math.round((currentIndex / frozenCards.length) * 100);

  // Interval previews for the current card
  const previews = currentCard.intervalPreviews;
  const againLabel = previews?.AGAIN?.humanLabel || '10m';
  const hardLabel = previews?.HARD?.humanLabel || '1d';
  const goodLabel = previews?.GOOD?.humanLabel || '3d';
  const easyLabel = previews?.EASY?.humanLabel || '7d';

  return (
    <div className="max-w-2xl mx-auto py-4 sm:py-8 space-y-6" data-testid="flashcard-study-active">
      {/* Top Header & Session Exit Action */}
      <div className="flex items-center justify-between gap-4">
        <Button
          variant="outline"
          size="sm"
          className="gap-1.5"
          onClick={() => {
            if (currentIndex > 0 && !window.confirm('Bạn có chắc muốn thoát phiên học? Các thẻ đã đánh giá thành công đã được lưu trên hệ thống.')) {
              return;
            }
            navigate('/learner/vocabulary');
          }}
        >
          <ArrowLeft className="h-4 w-4" /> Thoát phiên
        </Button>

        <div className="flex items-center gap-2">
          <Badge variant="outline" className="text-xs font-mono">
            {currentCard.deckTitle}
          </Badge>
          {formatStateBadge(currentCard.currentState)}
        </div>
      </div>

      {/* Progress Bar & Counter */}
      <div className="space-y-1.5">
        <div className="flex justify-between text-xs font-bold text-ink-muted">
          <span>Tiến độ phiên học</span>
          <span className="font-mono">
            {currentIndex + 1} / {frozenCards.length} thẻ ({progressPercent}%)
          </span>
        </div>
        <Progress value={progressPercent} className="h-2.5" aria-label="Tiến độ học hiện tại" />
      </div>

      {/* Conflict / Network Alert Notice */}
      {conflictError && (
        <Alert type="error" title={`Xung đột: ${conflictError.code}`}>
          <div className="space-y-2">
            <p>{conflictError.message}</p>
            <div className="flex flex-wrap gap-2 pt-1">
              <Button variant="outline" size="sm" onClick={handleRestartSession}>
                <RotateCw className="h-3.5 w-3.5 mr-1" /> Tải lại danh sách học
              </Button>
              {currentCard?.deckId && (
                <Button variant="outline" size="sm" onClick={() => navigate(`/learner/vocabulary/preview/${currentCard.deckId}`)}>
                  <Eye className="h-3.5 w-3.5 mr-1" /> Luyện tập tự do
                </Button>
              )}
            </div>
          </div>
        </Alert>
      )}

      {networkError && (
        <Alert type="warning" title="Mất kết nối hoặc phản hồi chậm">
          <div className="space-y-2">
            <p>{networkError}</p>
            {pendingSubmission && (
              <Button
                variant="primary"
                size="sm"
                onClick={() => handleRate(pendingSubmission.rating)}
                disabled={isSubmitting}
              >
                <RotateCw className="h-3.5 w-3.5 mr-1" /> Gửi lại kết quả (Cùng Request ID)
              </Button>
            )}
          </div>
        </Alert>
      )}

      {/* Flashcard Canvas */}
      <Card
        className="p-6 sm:p-10 bg-surface border-2 border-border shadow-hard min-h-[380px] flex flex-col justify-between transition-all"
        data-testid="study-flashcard"
      >
        {/* Front Face: English Word, IPA, POS */}
        <div className="space-y-6 text-center">
          <div className="space-y-2">
            <span className="text-xs font-bold uppercase tracking-widest text-ink-muted block">
              {currentCard.category}
            </span>
            <h1 className="text-3xl sm:text-5xl font-black text-foreground tracking-tight">
              {currentCard.englishWord}
            </h1>
            <div className="flex items-center justify-center gap-3">
              <span className="font-serif text-lg sm:text-xl italic text-ink-muted">
                /{currentCard.ipa}/
              </span>
              <Badge variant="default" className="text-xs font-bold">
                {currentCard.partOfSpeech}
              </Badge>
            </div>
          </div>

          {/* Reveal button on front face */}
          {!isRevealed && (
            <div className="pt-12">
              <Button
                variant="primary"
                size="lg"
                className="w-full sm:w-auto px-8 py-4 text-base font-bold gap-2 shadow-hard hover:translate-y-[-2px] transition-transform"
                onClick={() => setIsRevealed(true)}
                data-testid="reveal-answer-button"
              >
                <Eye className="h-5 w-5" /> Hiện đáp án (Phím Space / Enter)
              </Button>
            </div>
          )}

          {/* Back Face: Vietnamese Meaning, Examples, Tip */}
          {isRevealed && (
            <div className="pt-6 border-t-2 border-dashed border-border/80 space-y-6 text-left animate-fadeIn">
              {/* Vietnamese Meaning */}
              <div className="p-4 rounded-lg bg-primary/10 border-2 border-primary/40">
                <span className="text-xs font-bold text-ink-muted uppercase block">Ý nghĩa tiếng Việt</span>
                <p className="text-xl sm:text-2xl font-black text-foreground mt-0.5">
                  {currentCard.vietnameseMeaning}
                </p>
              </div>

              {/* Example Sentences */}
              <div className="space-y-2">
                <span className="text-xs font-bold text-ink-muted uppercase block">Câu ví dụ TOEIC</span>
                <p className="text-sm sm:text-base font-semibold text-foreground italic">
                  "{currentCard.exampleSentenceEn}"
                </p>
                <p className="text-xs sm:text-sm text-ink-muted">
                  &rarr; {currentCard.exampleSentenceVi}
                </p>
              </div>

              {/* TOEIC Tip if present */}
              {currentCard.toeicTip && (
                <div className="p-3 rounded bg-secondary/15 border border-secondary/40 flex items-start gap-2.5">
                  <Lightbulb className="h-4 w-4 text-secondary-dark shrink-0 mt-0.5" />
                  <div className="text-xs text-foreground">
                    <strong className="font-bold">Mẹo bài thi TOEIC:</strong> {currentCard.toeicTip}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        {/* Rating Controls (Only visible after reveal) */}
        {isRevealed && (
          <div className="pt-8 border-t-2 border-border mt-8 space-y-3">
            <div className="flex justify-between items-center text-xs font-bold text-ink-muted">
              <span>Đánh giá mức độ ghi nhớ (Phím 1, 2, 3, 4)</span>
              <span>Chu kỳ lặp lại tiếp theo</span>
            </div>

            {/* 2x2 grid on mobile, 4 columns on tablet/desktop */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
              {/* AGAIN */}
              <Button
                variant="destructive"
                className="flex flex-col py-3 h-auto text-center"
                disabled={isRatingLocked || Boolean(pendingSubmission && pendingSubmission.rating !== 'AGAIN')}
                onClick={() => handleRate('AGAIN')}
                data-testid="rate-again-button"
              >
                <span className="text-sm font-black">1. Again</span>
                <span className="text-[11px] font-normal opacity-90">Học lại ({againLabel})</span>
              </Button>

              {/* HARD */}
              <Button
                variant="outline"
                className="flex flex-col py-3 h-auto text-center border-amber-400 bg-amber-50 hover:bg-amber-100 dark:bg-amber-950/20 text-foreground"
                disabled={isRatingLocked || Boolean(pendingSubmission && pendingSubmission.rating !== 'HARD')}
                onClick={() => handleRate('HARD')}
                data-testid="rate-hard-button"
              >
                <span className="text-sm font-black">2. Hard</span>
                <span className="text-[11px] font-normal opacity-90">Khó ({hardLabel})</span>
              </Button>

              {/* GOOD */}
              <Button
                variant="primary"
                className="flex flex-col py-3 h-auto text-center"
                disabled={isRatingLocked || Boolean(pendingSubmission && pendingSubmission.rating !== 'GOOD')}
                onClick={() => handleRate('GOOD')}
                data-testid="rate-good-button"
              >
                <span className="text-sm font-black">3. Good</span>
                <span className="text-[11px] font-normal opacity-90">Tốt ({goodLabel})</span>
              </Button>

              {/* EASY */}
              <Button
                variant="secondary"
                className="flex flex-col py-3 h-auto text-center border-emerald-500 bg-emerald-50 hover:bg-emerald-100 dark:bg-emerald-950/20 text-foreground"
                disabled={isRatingLocked || Boolean(pendingSubmission && pendingSubmission.rating !== 'EASY')}
                onClick={() => handleRate('EASY')}
                data-testid="rate-easy-button"
              >
                <span className="text-sm font-black">4. Easy</span>
                <span className="text-[11px] font-normal opacity-90">Dễ ({easyLabel})</span>
              </Button>
            </div>
          </div>
        )}
      </Card>
    </div>
  );
}
