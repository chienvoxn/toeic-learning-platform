import { useCallback, useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiClientError,
  fetchGameMe,
  fetchStudyQueue,
  GameMeResponse,
  ReviewRating,
  StudyCardView,
  StudyQueueView,
  submitReview,
} from '@/api';
import { GAME_ME_QUERY_KEY } from '@/features/game/useGameMe';
import { generateUuidV4 } from '@/lib/uuid';
import { shouldRetryVocabularyError } from './useVocabularyDecks';

export interface XpGainState {
  xpDelta: number;
  leveledUpTo: number | null;
}

const GAME_POLL_MAX_ATTEMPTS = 3;
const GAME_POLL_INTERVAL_MS = 1500;
const SUBMIT_503_MAX_RETRIES = 2;

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function useFlashcardStudy(deckId?: string) {
  const queryClient = useQueryClient();

  const queueQuery = useQuery<StudyQueueView>({
    queryKey: ['vocabulary', 'queue', deckId ?? 'all'],
    queryFn: () => fetchStudyQueue(deckId, 20),
    staleTime: 0,
    refetchOnMount: 'always',
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    refetchInterval: false,
    retry: shouldRetryVocabularyError,
  });

  const [currentIndex, setCurrentIndex] = useState(0);
  const [isFlipped, setIsFlipped] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [reviewedCount, setReviewedCount] = useState(0);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [deckUnavailable, setDeckUnavailable] = useState(false);
  const [xpGain, setXpGain] = useState<XpGainState | null>(null);

  const pendingRequestRef = useRef<{
    requestId: string;
    cardId: string;
    rating: ReviewRating;
    expectedVersion: number;
  } | null>(null);
  const isSubmittingRef = useRef(false);
  const isMountedRef = useRef(true);

  useEffect(() => {
    isMountedRef.current = true;
    return () => {
      isMountedRef.current = false;
    };
  }, []);

  const cards = queueQuery.data?.cards ?? [];
  const currentCard: StudyCardView | null =
    currentIndex < cards.length ? cards[currentIndex] : null;
  const isCompleted =
    !queueQuery.isLoading && !queueQuery.isError && cards.length > 0 && currentCard === null;
  const isEmptyQueue =
    !queueQuery.isLoading && !queueQuery.isError && cards.length === 0;

  // Auto-dismiss XP toast after 3.5s; clean up timer on change/unmount
  useEffect(() => {
    if (!xpGain) return;
    const timer = setTimeout(() => {
      if (isMountedRef.current) {
        setXpGain(null);
      }
    }, 3500);
    return () => clearTimeout(timer);
  }, [xpGain]);

  // Clear XP toast and invalidate queue/decks when session completes
  useEffect(() => {
    if (isCompleted) {
      setXpGain(null);
      void queryClient.invalidateQueries({
        queryKey: ['vocabulary', 'queue'],
        refetchType: 'none',
      });
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'decks'] });
    }
  }, [isCompleted, queryClient]);

  const queueUnavailable =
    queueQuery.isError &&
    queueQuery.error instanceof ApiClientError &&
    (queueQuery.error.status === 404 ||
      queueQuery.error.code === 'DECK_UNAVAILABLE');
  const effectiveDeckUnavailable = deckUnavailable || queueUnavailable;

  // Reset pending request when active card changes
  useEffect(() => {
    if (
      pendingRequestRef.current &&
      (!currentCard || pendingRequestRef.current.cardId !== currentCard.cardId)
    ) {
      pendingRequestRef.current = null;
    }
  }, [currentCard]);

  const refreshGameWithRetry = useCallback(
    async (prevGame: GameMeResponse | undefined) => {
      await queryClient.invalidateQueries({ queryKey: GAME_ME_QUERY_KEY });

      for (let attempt = 0; attempt < GAME_POLL_MAX_ATTEMPTS; attempt += 1) {
        if (!isMountedRef.current) return;
        try {
          const latest = await queryClient.fetchQuery<GameMeResponse>({
            queryKey: GAME_ME_QUERY_KEY,
            queryFn: fetchGameMe,
            staleTime: 0,
          });
          if (!isMountedRef.current) return;

          if (prevGame) {
            const xpDelta = latest.totalXp - prevGame.totalXp;
            const leveledUp = latest.level > prevGame.level;
            if (xpDelta > 0 || leveledUp) {
              setXpGain({
                xpDelta: Math.max(0, xpDelta),
                leveledUpTo: leveledUp ? latest.level : null,
              });
              return;
            }
          } else {
            return;
          }
        } catch {
          // Game API unavailable (404/501/network) — study continues normally
          return;
        }

        if (attempt < GAME_POLL_MAX_ATTEMPTS - 1) {
          await delay(GAME_POLL_INTERVAL_MS);
        }
      }
    },
    [queryClient]
  );

  const flip = useCallback(() => {
    setIsFlipped((prev) => !prev);
  }, []);

  const rate = useCallback(
    async (rating: ReviewRating) => {
      if (!currentCard || isSubmittingRef.current) return;

      isSubmittingRef.current = true;

      try {
        const pending = pendingRequestRef.current;
      const isSamePendingAttempt =
        pending !== null &&
        pending.cardId === currentCard.cardId &&
        pending.rating === rating &&
        pending.expectedVersion === currentCard.version;

      const requestId = isSamePendingAttempt
        ? pending.requestId
        : generateUuidV4();

      pendingRequestRef.current = {
        requestId,
        cardId: currentCard.cardId,
        rating,
        expectedVersion: currentCard.version,
      };

      setIsSubmitting(true);
      setStatusMessage(null);
      setXpGain(null);

      const prevGame = queryClient.getQueryData<GameMeResponse>(GAME_ME_QUERY_KEY);

      let attempt = 0;
      while (attempt <= SUBMIT_503_MAX_RETRIES) {
        try {
          await submitReview({
            requestId,
            cardId: currentCard.cardId,
            rating,
            expectedVersion: currentCard.version,
          });

          if (!isMountedRef.current) return;

          // Advance to next card and clear pending requestId
          pendingRequestRef.current = null;
          setReviewedCount((prev) => prev + 1);
          setCurrentIndex((prev) => prev + 1);
          setIsFlipped(false);
          setIsSubmitting(false);

          // Invalidate & poll server XP/level (never computed on client)
          void refreshGameWithRetry(prevGame);
          void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'decks'] });
          return;
        } catch (err) {
          if (!isMountedRef.current) return;

          if (err instanceof ApiClientError) {
            if (err.status === 503 && attempt < SUBMIT_503_MAX_RETRIES) {
              attempt += 1;
              continue;
            }

            if (err.status === 404 || err.code === 'DECK_UNAVAILABLE') {
              setDeckUnavailable(true);
              setStatusMessage('Bộ từ vựng không còn khả dụng.');
              setIsSubmitting(false);
              return;
            }

            if (
              err.status === 409 &&
              (err.code === 'STALE_VERSION' ||
                err.code === 'CARD_NOT_DUE' ||
                err.code === 'REQUEST_ID_PAYLOAD_MISMATCH')
            ) {
              pendingRequestRef.current = null;
              setStatusMessage('Thẻ đã được cập nhật, đang tải lại hàng đợi.');
              setCurrentIndex(0);
              setIsFlipped(false);
              setIsSubmitting(false);
              void queueQuery.refetch();
              return;
            }

            if (err.status === 503) {
              setStatusMessage(
                'Dịch vụ tạm thời gián đoạn. Vui lòng thử lại sau.'
              );
              setIsSubmitting(false);
              return;
            }

            if (err.status === 0) {
              // Network error: keep current card AND keep same requestId for retry
              setStatusMessage(
                'Lỗi kết nối mạng. Nhấn lại để thử gửi với cùng yêu cầu.'
              );
              setIsSubmitting(false);
              return;
            }

            setStatusMessage('Không thể ghi nhận đánh giá. Vui lòng thử lại.');
            setIsSubmitting(false);
            return;
          }

          setStatusMessage('Không thể ghi nhận đánh giá. Vui lòng thử lại.');
          setIsSubmitting(false);
          return;
        }
      }
      } catch {
        if (isMountedRef.current) {
          setStatusMessage('Không thể ghi nhận đánh giá. Vui lòng thử lại.');
          setIsSubmitting(false);
        }
      } finally {
        isSubmittingRef.current = false;
      }
    },
    [currentCard, isSubmitting, queryClient, queueQuery, refreshGameWithRetry]
  );

  return {
    queueQuery,
    cards,
    currentCard,
    currentIndex,
    isFlipped,
    isSubmitting,
    reviewedCount,
    isCompleted,
    isEmptyQueue,
    statusMessage,
    deckUnavailable: effectiveDeckUnavailable,
    xpGain,
    flip,
    rate,
  };
}
