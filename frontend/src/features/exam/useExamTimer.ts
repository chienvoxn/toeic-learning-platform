import { useState, useEffect, useRef } from 'react';

const computeInitialSeconds = (totalQuestions: number, countdownMinutes?: number) =>
  countdownMinutes ? countdownMinutes * 60 : Math.max(15 * 60, totalQuestions * 75);

/**
 * Tracks active practice time, excluding ticks while the tab is hidden.
 * Structured attempts cap elapsed time at the configured duration.
 * Legacy quizzes keep counting after their estimated countdown reaches zero.
 */
export function useExamTimer(
  totalQuestions: number,
  countdownMinutes?: number,
  sessionKey?: string,
  restoredElapsed?: number
) {
  const initialSeconds = computeInitialSeconds(totalQuestions, countdownMinutes);

  const [secondsRemaining, setSecondsRemaining] = useState<number>(initialSeconds);
  const [elapsedSeconds, setElapsedSeconds] = useState<number>(0);
  const [isRunning, setIsRunning] = useState<boolean>(true);
  const initializedSessionRef = useRef<string | null>(
    totalQuestions > 0 || Boolean(countdownMinutes)
      ? sessionKey ?? `q:${totalQuestions}:${countdownMinutes ?? 'default'}`
      : null
  );
  const lastSessionKeyRef = useRef<string | undefined>(sessionKey);

  // Reset initialization marker when navigating to a distinct attempt session
  useEffect(() => {
    if (lastSessionKeyRef.current !== sessionKey) {
      lastSessionKeyRef.current = sessionKey;
      initializedSessionRef.current = null;
      setElapsedSeconds(0);
      setSecondsRemaining(computeInitialSeconds(totalQuestions, countdownMinutes));
    }
  }, [sessionKey, totalQuestions, countdownMinutes]);

  // Initialize countdown once attempt questions finish loading (totalQuestions > 0)
  useEffect(() => {
    const canInitialize = totalQuestions > 0 || Boolean(countdownMinutes);
    if (!canInitialize) return;

    const effectiveKey = sessionKey ?? `q:${totalQuestions}:${countdownMinutes ?? 'default'}`;
    if (initializedSessionRef.current === null) {
      initializedSessionRef.current = effectiveKey;
      setSecondsRemaining(computeInitialSeconds(totalQuestions, countdownMinutes));
      setElapsedSeconds(0);
    }
  }, [totalQuestions, countdownMinutes, sessionKey]);

  useEffect(() => {
    if (!isRunning || !countdownMinutes) return;
    let since = document.visibilityState === 'hidden' ? null : performance.now();
    let partial = 0;
    const tick = () => {
      if (since === null) return;
      const now = performance.now();
      partial += now - since;
      since = now;
      const seconds = Math.floor(partial / 1000);
      if (seconds === 0) return;
      partial -= seconds * 1000;
      setElapsedSeconds((prev) => Math.min(initialSeconds, prev + seconds));
      setSecondsRemaining((prev) => Math.max(0, prev - seconds));
    };
    const handleVisibility = () => {
      if (document.visibilityState === 'hidden') {
        tick();
        since = null;
      } else {
        since = performance.now();
      }
    };
    const interval = window.setInterval(tick, 1000);
    document.addEventListener('visibilitychange', handleVisibility);
    return () => {
      window.clearInterval(interval);
      document.removeEventListener('visibilitychange', handleVisibility);
    };
  }, [isRunning, countdownMinutes, initialSeconds, sessionKey]);

  useEffect(() => {
    if (!isRunning || countdownMinutes || totalQuestions === 0) {
      return;
    }

    const interval = window.setInterval(() => {
      if (document.visibilityState === "hidden") return;
      setElapsedSeconds((prev) => Math.min(86400, prev + 1));
      setSecondsRemaining((prev) => Math.max(0, prev - 1));
    }, 1000);

    return () => window.clearInterval(interval);
  }, [isRunning, totalQuestions, countdownMinutes]);

  useEffect(() => {
    if (restoredElapsed !== undefined) {
      setElapsedSeconds(countdownMinutes ? Math.min(initialSeconds, restoredElapsed) : restoredElapsed);
      setSecondsRemaining(Math.max(0, initialSeconds - restoredElapsed));
    }
  }, [sessionKey, initialSeconds, countdownMinutes, restoredElapsed]);

  const formatTime = (totalSecs: number) => {
    const mins = Math.floor(totalSecs / 60);
    const secs = totalSecs % 60;
    return `${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`;
  };

  const isWarning = secondsRemaining <= 5 * 60 && secondsRemaining > 0;
  const isTimeUp = secondsRemaining === 0;

  return {
    elapsedSeconds,
    isCurrentSession: lastSessionKeyRef.current === sessionKey,
    secondsRemaining,
    formattedRemaining: formatTime(secondsRemaining),
    formattedElapsed: formatTime(elapsedSeconds),
    isWarning,
    isTimeUp,
    pause: () => setIsRunning(false),
    resume: () => setIsRunning(true),
  };
}
