import { PlayerAdapter, PlayerSourceType } from '../player/PlayerAdapter';

export const MAX_DICTATION_REPLAYS = 3;
export const DICTATION_POLL_INTERVAL_MS = 100;

export function getDictationStopToleranceSec(sourceType: PlayerSourceType): number {
  return sourceType === 'YOUTUBE' ? 0.5 : 0.25;
}

/**
 * Skip segments out of media bounds ONLY when duration > 0.
 * When duration === 0 (metadata not loaded yet), do not skip.
 */
export function isSegmentWithinDuration(
  startSec: number,
  endSec: number,
  durationSec: number
): boolean {
  if (durationSec <= 0) {
    return true;
  }
  if (startSec >= durationSec) {
    return false;
  }
  if (endSec > durationSec + 1) {
    return false;
  }
  return true;
}

export interface DictationClipState {
  hasPlayedInitial: boolean;
  replaysUsed: number;
  maxReplays: number;
  isPlaying: boolean;
  canPlay: boolean;
}

export interface DictationClipController {
  getState(): DictationClipState;
  playSegment(startSec: number, endSec: number): Promise<boolean>;
  stop(): void;
  resetForNewSegment(): void;
  handleVisibilityChange(hidden: boolean): void;
  destroy(): void;
}

export function createDictationClipController(
  adapter: PlayerAdapter,
  onStateChange?: (state: DictationClipState) => void
): DictationClipController {
  let hasPlayedInitial = false;
  let replaysUsed = 0;
  let isPlaying = false;
  let waitingForPlayingEvent = false;
  let activeEndSec: number | null = null;
  let pollTimer: ReturnType<typeof setInterval> | null = null;
  let destroyed = false;

  const toleranceSec = getDictationStopToleranceSec(adapter.sourceType);

  const getState = (): DictationClipState => {
    const canPlay = !hasPlayedInitial || replaysUsed < MAX_DICTATION_REPLAYS;
    return {
      hasPlayedInitial,
      replaysUsed,
      maxReplays: MAX_DICTATION_REPLAYS,
      isPlaying,
      canPlay,
    };
  };

  const emit = () => {
    onStateChange?.(getState());
  };

  const clearPoll = () => {
    if (pollTimer !== null) {
      clearInterval(pollTimer);
      pollTimer = null;
    }
  };

  const stop = () => {
    clearPoll();
    activeEndSec = null;
    if (isPlaying || waitingForPlayingEvent) {
      const wasPlaying = isPlaying;
      isPlaying = false;
      waitingForPlayingEvent = false;
      adapter.pause();
      if (wasPlaying) {
        emit();
      }
    }
  };

  const startPoll = (endSec: number) => {
    clearPoll();
    activeEndSec = endSec;
    pollTimer = setInterval(() => {
      if (destroyed || activeEndSec === null) {
        clearPoll();
        return;
      }
      if (adapter.currentTime >= activeEndSec - toleranceSec) {
        stop();
      }
    }, DICTATION_POLL_INTERVAL_MS);
  };

  const offState = adapter.onStateChange((state) => {
    if (destroyed) return;
    if (state === 'playing') {
      if (typeof document !== 'undefined' && document.hidden) {
        waitingForPlayingEvent = false;
        isPlaying = false;
        clearPoll();
        adapter.pause();
        emit();
        return;
      }
      if (waitingForPlayingEvent) {
        waitingForPlayingEvent = false;
        if (!hasPlayedInitial) {
          hasPlayedInitial = true;
        } else {
          replaysUsed = Math.min(MAX_DICTATION_REPLAYS, replaysUsed + 1);
        }
        isPlaying = true;
        emit();
      }
    } else if (state === 'paused' || state === 'ended' || state === 'error') {
      if (isPlaying || waitingForPlayingEvent) {
        waitingForPlayingEvent = false;
        isPlaying = false;
        clearPoll();
        activeEndSec = null;
        emit();
      }
    }
  });

  const playSegment = async (startSec: number, endSec: number): Promise<boolean> => {
    if (destroyed) return false;
    if (typeof document !== 'undefined' && document.hidden) {
      return false;
    }
    if (hasPlayedInitial && replaysUsed >= MAX_DICTATION_REPLAYS) {
      return false;
    }

    waitingForPlayingEvent = true;
    adapter.seek(startSec);
    startPoll(endSec);
    try {
      await adapter.play();
      return true;
    } catch {
      waitingForPlayingEvent = false;
      clearPoll();
      activeEndSec = null;
      return false;
    }
  };

  const resetForNewSegment = () => {
    stop();
    hasPlayedInitial = false;
    replaysUsed = 0;
    emit();
  };

  const handleVisibilityChange = (hidden: boolean) => {
    if (hidden) {
      waitingForPlayingEvent = false;
      if (isPlaying) {
        stop();
      } else {
        clearPoll();
        adapter.pause();
      }
    }
  };

  const destroy = () => {
    if (destroyed) return;
    destroyed = true;
    clearPoll();
    offState();
    waitingForPlayingEvent = false;
    isPlaying = false;
    activeEndSec = null;
  };

  return {
    getState,
    playSegment,
    stop,
    resetForNewSegment,
    handleVisibilityChange,
    destroy,
  };
}
