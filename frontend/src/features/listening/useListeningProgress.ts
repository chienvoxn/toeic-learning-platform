import { useCallback, useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  extractListeningErrorPayload,
  getProgress,
  putProgress,
} from '@/api/listening';
import { ListeningProgress } from '@/types/listening';
import { PlayerAdapter } from './player/PlayerAdapter';

const PROGRESS_SAVE_INTERVAL_MS = 15_000;

export interface UseListeningProgressOptions {
  lessonId: string;
  adapter: PlayerAdapter | null;
  enabled?: boolean;
}

export interface UseListeningProgressResult {
  initialProgress: ListeningProgress | null;
  isLoadingProgress: boolean;
  saveWarning: string | null;
  isSaving: boolean;
  recordRateChange: (rate: number) => void;
  recordUserSeek: () => void;
  flushProgressNow: (ended?: boolean) => Promise<void>;
}

export function useListeningProgress({
  lessonId,
  adapter,
  enabled = true,
}: UseListeningProgressOptions): UseListeningProgressResult {
  const queryClient = useQueryClient();
  const [saveWarning, setSaveWarning] = useState<string | null>(null);
  const [isSaving, setIsSaving] = useState(false);

  const lastPositionMsRef = useRef<number>(0);
  const maxPositionMsRef = useRef<number>(0);
  const playbackRateRef = useRef<number>(1);
  const lastSavedAtMsRef = useRef<number>(0);
  const isDirtyRef = useRef<boolean>(false);
  const pendingEndedRef = useRef<boolean>(false);
  const initializedFromServerRef = useRef<boolean>(false);
  const hasPlaybackActivityRef = useRef(false);
  const inFlightRef = useRef<boolean>(false);

  const progressQuery = useQuery({
    queryKey: ['listening', 'progress', 'detail', lessonId],
    enabled: Boolean(lessonId) && enabled,
    queryFn: async (): Promise<ListeningProgress | null> => {
      try {
        return await getProgress(lessonId);
      } catch (error) {
        const payload = extractListeningErrorPayload(error);
        if (payload?.status === 404 || payload?.code === 'NOT_FOUND') {
          return null;
        }
        throw error;
      }
    },
  });

  useEffect(() => {
    initializedFromServerRef.current = false;
    hasPlaybackActivityRef.current = false;
    lastPositionMsRef.current = 0;
    maxPositionMsRef.current = 0;
    playbackRateRef.current = 1;
    lastSavedAtMsRef.current = 0;
    isDirtyRef.current = false;
    pendingEndedRef.current = false;
    setSaveWarning(null);
  }, [lessonId]);

  useEffect(() => {
    if (initializedFromServerRef.current) return;
    if (progressQuery.isSuccess) {
      initializedFromServerRef.current = true;
      const saved = progressQuery.data;
      if (saved) {
        maxPositionMsRef.current = Math.max(
          maxPositionMsRef.current,
          saved.maxPositionMs,
          saved.lastPositionMs
        );
        if (!hasPlaybackActivityRef.current) {
          lastPositionMsRef.current = Math.max(0, saved.lastPositionMs);
          playbackRateRef.current = saved.playbackRate > 0 ? saved.playbackRate : 1;
        }
      }
    }
  }, [progressQuery.isSuccess, progressQuery.data]);

  const syncRefsFromAdapter = useCallback((currentAdapter: PlayerAdapter) => {
    const currentMs = Math.max(0, Math.round(currentAdapter.currentTime * 1000));
    // A player waiting for metadata can report 0 before applying the saved seek.
    if (!hasPlaybackActivityRef.current && currentMs === 0 && lastPositionMsRef.current > 0) {
      return;
    }
    lastPositionMsRef.current = currentMs;
    if (currentMs > maxPositionMsRef.current) {
      maxPositionMsRef.current = currentMs;
    }
    const rate = currentAdapter.getRate();
    if (Number.isFinite(rate) && rate > 0) {
      playbackRateRef.current = rate;
    }
  }, []);

  const persistProgress = useCallback(
    async (endedFlag: boolean) => {
      if (!lessonId || !enabled) return;
      if (
        !initializedFromServerRef.current &&
        (!hasPlaybackActivityRef.current || lastPositionMsRef.current === 0)
      ) {
        return;
      }
      if (inFlightRef.current && !endedFlag) {
        return;
      }

      const endedToSend = endedFlag || pendingEndedRef.current;
      const payload = {
        lastPositionMs: Math.max(0, Math.round(lastPositionMsRef.current)),
        maxPositionMs: Math.max(
          Math.max(0, Math.round(maxPositionMsRef.current)),
          Math.max(0, Math.round(lastPositionMsRef.current))
        ),
        playbackRate:
          Number.isFinite(playbackRateRef.current) && playbackRateRef.current > 0
            ? playbackRateRef.current
            : 1,
        ended: endedToSend,
      };

      inFlightRef.current = true;
      setIsSaving(true);
      lastSavedAtMsRef.current = Date.now();

      try {
        const updated = await putProgress(lessonId, payload);
        maxPositionMsRef.current = Math.max(
          maxPositionMsRef.current,
          updated.maxPositionMs
        );
        pendingEndedRef.current = false;
        isDirtyRef.current = false;
        setSaveWarning(null);
        queryClient.setQueryData(
          ['listening', 'progress', 'detail', lessonId],
          updated
        );
        void queryClient.invalidateQueries({
          queryKey: ['listening', 'progress', 'mine'],
        });
      } catch {
        // 503 DEPENDENCY_UNAVAILABLE or network error MUST NOT interrupt playback.
        // Keep latest values & dirty/ended flags so the next save retries automatically.
        isDirtyRef.current = true;
        if (endedToSend) {
          pendingEndedRef.current = true;
        }
        setSaveWarning(
          'Tạm thời chưa đồng bộ được tiến độ lên máy chủ. Việc phát vẫn tiếp tục và hệ thống sẽ tự thử lại.'
        );
      } finally {
        inFlightRef.current = false;
        setIsSaving(false);
      }
    },
    [lessonId, enabled, queryClient]
  );

  const flushProgressNow = useCallback(
    async (ended = false) => {
      if (adapter) {
        syncRefsFromAdapter(adapter);
      }
      if (ended) {
        pendingEndedRef.current = true;
      }
      isDirtyRef.current = true;
      await persistProgress(ended);
    },
    [adapter, syncRefsFromAdapter, persistProgress]
  );

  const recordRateChange = useCallback((rate: number) => {
    if (Number.isFinite(rate) && rate > 0) {
      playbackRateRef.current = rate;
      isDirtyRef.current = true;
    }
  }, []);

  const recordUserSeek = useCallback(() => {
    hasPlaybackActivityRef.current = true;
  }, []);

  useEffect(() => {
    if (!adapter || !enabled) {
      return;
    }

    let isPlaying = false;
    const offTimeUpdate = adapter.onTimeUpdate(() => {
      syncRefsFromAdapter(adapter);
      isDirtyRef.current = true;

      // Adapters emit time updates while loading metadata and restoring the saved seek.
      if (!isPlaying) return;
      const now = Date.now();
      if (now - lastSavedAtMsRef.current >= PROGRESS_SAVE_INTERVAL_MS) {
        void persistProgress(false);
      }
    });

    const offStateChange = adapter.onStateChange((state) => {
      isPlaying = state === 'playing';
      if (isPlaying) hasPlaybackActivityRef.current = true;
      if (state === 'paused') {
        syncRefsFromAdapter(adapter);
        isDirtyRef.current = true;
        void persistProgress(false);
      }
    });

    const offEnded = adapter.onEnded(() => {
      syncRefsFromAdapter(adapter);
      pendingEndedRef.current = true;
      isDirtyRef.current = true;
      void persistProgress(true);
    });

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'hidden') {
        syncRefsFromAdapter(adapter);
        isDirtyRef.current = true;
        void persistProgress(pendingEndedRef.current);
      }
    };

    const handlePageHide = () => {
      syncRefsFromAdapter(adapter);
      isDirtyRef.current = true;
      void persistProgress(pendingEndedRef.current);
    };

    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('pagehide', handlePageHide);

    return () => {
      offTimeUpdate();
      offStateChange();
      offEnded();
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      window.removeEventListener('pagehide', handlePageHide);

      syncRefsFromAdapter(adapter);
      if (isDirtyRef.current || pendingEndedRef.current) {
        void persistProgress(pendingEndedRef.current);
      }
    };
  }, [adapter, enabled, syncRefsFromAdapter, persistProgress]);

  return {
    initialProgress: progressQuery.data ?? null,
    isLoadingProgress: progressQuery.isLoading,
    saveWarning,
    isSaving,
    recordRateChange,
    recordUserSeek,
    flushProgressNow,
  };
}
