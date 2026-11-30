import {
  clearMediaPlayback,
  extractListeningErrorPayload,
  startLessonPlayback,
  startMediaPlayback,
} from '@/api/listening';
import { PlaybackResponse } from '@/types/listening';

const MAX_RECOVERY_ATTEMPTS = 3;
const RECOVERY_WINDOW_MS = 60_000;
const DEFAULT_RECOVERY_BACKOFF_MS = [1000, 2000, 4000] as const;
const STOP_TIMEOUT_MS = 2000;
const MIN_RENEW_DELAY_MS = 1000;
const MAX_TIMEOUT_MS = 2_147_483_647;

export type PlaybackSessionStatus =
  | 'IDLE'
  | 'ACTIVE'
  | 'RECOVERING'
  | 'UNAVAILABLE'
  | 'FORBIDDEN'
  | 'RETRY_EXHAUSTED'
  | 'STOPPED';

export interface PlaybackSessionState {
  sessionId: string;
  mediaId: string;
  lessonId?: string;
  status: PlaybackSessionStatus;
  url: string | null;
  expiresAt: string | null;
  renewAfter: string | null;
  lastError?: unknown;
}

export interface StartPlaybackOptions {
  mediaId: string;
  lessonId?: string;
  fetchPlayback?: () => Promise<PlaybackResponse>;
  onUrlChange?: (url: string, session: PlaybackSessionState) => void;
  onStateChange?: (session: PlaybackSessionState) => void;
  onTerminalError?: (
    status: 'UNAVAILABLE' | 'FORBIDDEN' | 'RETRY_EXHAUSTED',
    error: unknown
  ) => void;
  now?: () => number;
  recoveryBackoffMs?: readonly number[];
}

export interface RecoverPlaybackOptions {
  getCurrentTime: () => number;
  manual?: boolean;
}

export type RecoverPlaybackResult =
  | {
      recovered: true;
      status: 'ACTIVE';
      url: string;
      urlChanged: boolean;
      seekToSeconds: number;
    }
  | {
      recovered: false;
      status: 'UNAVAILABLE' | 'FORBIDDEN' | 'RETRY_EXHAUSTED' | 'STOPPED';
      error?: unknown;
    };

interface InternalSession {
  sessionId: string;
  mediaId: string;
  lessonId?: string;
  status: PlaybackSessionStatus;
  url: string | null;
  expiresAt: string | null;
  renewAfter: string | null;
  lastError?: unknown;
  fetchPlayback: () => Promise<PlaybackResponse>;
  onUrlChange?: (url: string, session: PlaybackSessionState) => void;
  onStateChange?: (session: PlaybackSessionState) => void;
  onTerminalError?: (
    status: 'UNAVAILABLE' | 'FORBIDDEN' | 'RETRY_EXHAUSTED',
    error: unknown
  ) => void;
  now: () => number;
  recoveryBackoffMs: readonly number[];
  renewTimer: ReturnType<typeof setTimeout> | null;
  recoveryTimestamps: number[];
  abortController: AbortController;
  disposed: boolean;
}

function toSnapshot(session: InternalSession): PlaybackSessionState {
  return {
    sessionId: session.sessionId,
    mediaId: session.mediaId,
    lessonId: session.lessonId,
    status: session.status,
    url: session.url,
    expiresAt: session.expiresAt,
    renewAfter: session.renewAfter,
    lastError: session.lastError,
  };
}

function classifyTerminalStatus(
  error: unknown
): 'FORBIDDEN' | 'UNAVAILABLE' | null {
  const payload = extractListeningErrorPayload(error);
  const httpStatus = payload?.status;
  if (httpStatus === 403 || payload?.code === 'FORBIDDEN') {
    return 'FORBIDDEN';
  }
  if (
    httpStatus === 404 ||
    httpStatus === 410 ||
    payload?.code === 'NOT_FOUND' ||
    payload?.code === 'LESSON_UNAVAILABLE' ||
    payload?.code === 'MEDIA_UNAVAILABLE'
  ) {
    return 'UNAVAILABLE';
  }
  return null;
}

function computeRenewDelayMs(
  renewAfter: string | null,
  expiresAt: string | null,
  nowMs: number
): number | null {
  if (renewAfter) {
    const target = Date.parse(renewAfter);
    if (!Number.isNaN(target)) {
      return Math.min(MAX_TIMEOUT_MS, Math.max(MIN_RENEW_DELAY_MS, target - nowMs));
    }
  }
  if (expiresAt) {
    const exp = Date.parse(expiresAt);
    if (!Number.isNaN(exp)) {
      return Math.min(MAX_TIMEOUT_MS, Math.max(MIN_RENEW_DELAY_MS, exp - 60_000 - nowMs));
    }
  }
  return null;
}

function waitAbortable(ms: number, signal: AbortSignal): Promise<boolean> {
  if (signal.aborted) {
    return Promise.resolve(false);
  }
  if (ms <= 0) {
    return Promise.resolve(true);
  }
  return new Promise<boolean>((resolve) => {
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve(true);
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      resolve(false);
    };
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

async function clearMediaPlaybackBounded(mediaId: string): Promise<void> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      clearMediaPlayback(mediaId).catch(() => undefined),
      new Promise<void>((resolve) => {
        timer = setTimeout(resolve, STOP_TIMEOUT_MS);
      }),
    ]);
  } catch {
    // Swallow cleanup errors during stop/logout
  } finally {
    if (timer !== undefined) {
      clearTimeout(timer);
    }
  }
}

export class PlaybackSessionManager {
  private readonly sessions = new Map<string, InternalSession>();

  hasActive(): boolean {
    return this.sessions.size > 0;
  }

  getSession(sessionId: string): PlaybackSessionState | undefined {
    const session = this.sessions.get(sessionId);
    return session ? toSnapshot(session) : undefined;
  }

  async start(options: StartPlaybackOptions): Promise<PlaybackSessionState> {
    const sessionId = options.mediaId;
    this.disposeSessionTimers(sessionId);

    const fetchPlayback =
      options.fetchPlayback ??
      (options.lessonId
        ? () => startLessonPlayback(options.lessonId!)
        : () => startMediaPlayback(options.mediaId));

    const session: InternalSession = {
      sessionId,
      mediaId: options.mediaId,
      lessonId: options.lessonId,
      status: 'IDLE',
      url: null,
      expiresAt: null,
      renewAfter: null,
      fetchPlayback,
      onUrlChange: options.onUrlChange,
      onStateChange: options.onStateChange,
      onTerminalError: options.onTerminalError,
      now: options.now ?? (() => Date.now()),
      recoveryBackoffMs: options.recoveryBackoffMs ?? DEFAULT_RECOVERY_BACKOFF_MS,
      renewTimer: null,
      recoveryTimestamps: [],
      abortController: new AbortController(),
      disposed: false,
    };

    this.sessions.set(sessionId, session);

    try {
      const response = await session.fetchPlayback();
      if (session.disposed || this.sessions.get(sessionId) !== session) {
        return toSnapshot(session);
      }

      if (response.sourceType !== 'UPLOAD') {
        this.sessions.delete(sessionId);
        session.status = 'STOPPED';
        return toSnapshot(session);
      }

      this.applyStreamResponse(session, response.stream.url, response.stream.expiresAt, response.stream.renewAfter);
      return toSnapshot(session);
    } catch (error) {
      if (session.disposed) {
        return toSnapshot(session);
      }
      const terminal = classifyTerminalStatus(error);
      if (terminal) {
        this.markTerminal(session, terminal, error);
      } else {
        session.lastError = error;
      }
      throw error;
    }
  }

  async recover(
    sessionId: string,
    options: RecoverPlaybackOptions
  ): Promise<RecoverPlaybackResult> {
    const session = this.sessions.get(sessionId);
    if (!session || session.disposed) {
      return { recovered: false, status: 'STOPPED' };
    }

    if (
      !options.manual &&
      (session.status === 'UNAVAILABLE' ||
        session.status === 'FORBIDDEN' ||
        session.status === 'RETRY_EXHAUSTED')
    ) {
      return { recovered: false, status: session.status, error: session.lastError };
    }

    if (options.manual) {
      session.recoveryTimestamps = [];
    }

    const seekToSeconds = Math.max(0, options.getCurrentTime() || 0);
    session.status = 'RECOVERING';
    session.onStateChange?.(toSnapshot(session));

    while (!session.disposed && this.sessions.get(sessionId) === session) {
      const nowMs = session.now();
      session.recoveryTimestamps = session.recoveryTimestamps.filter(
        (ts) => nowMs - ts < RECOVERY_WINDOW_MS
      );

      const attemptIndex = session.recoveryTimestamps.length;
      if (attemptIndex >= MAX_RECOVERY_ATTEMPTS) {
        const exhaustedErr =
          session.lastError ??
          new Error('Đã vượt quá số lần khôi phục phiên phát cho phép.');
        this.markTerminal(session, 'RETRY_EXHAUSTED', exhaustedErr);
        return {
          recovered: false,
          status: 'RETRY_EXHAUSTED',
          error: exhaustedErr,
        };
      }

      const delayMs =
        session.recoveryBackoffMs[
          Math.min(attemptIndex, session.recoveryBackoffMs.length - 1)
        ] ?? 1000;

      const continued = await waitAbortable(delayMs, session.abortController.signal);
      if (!continued || session.disposed || this.sessions.get(sessionId) !== session) {
        return { recovered: false, status: 'STOPPED' };
      }

      const attemptTime = session.now();
      session.recoveryTimestamps = session.recoveryTimestamps.filter(
        (ts) => attemptTime - ts < RECOVERY_WINDOW_MS
      );
      if (session.recoveryTimestamps.length >= MAX_RECOVERY_ATTEMPTS) {
        const exhaustedErr =
          session.lastError ??
          new Error('Đã vượt quá số lần khôi phục phiên phát cho phép.');
        this.markTerminal(session, 'RETRY_EXHAUSTED', exhaustedErr);
        return {
          recovered: false,
          status: 'RETRY_EXHAUSTED',
          error: exhaustedErr,
        };
      }

      session.recoveryTimestamps.push(attemptTime);

      try {
        const response = await session.fetchPlayback();
        if (session.disposed || this.sessions.get(sessionId) !== session) {
          return { recovered: false, status: 'STOPPED' };
        }
        if (response.sourceType !== 'UPLOAD') {
          this.markTerminal(
            session,
            'UNAVAILABLE',
            new Error('Nguồn phát không phải dạng media stream.')
          );
          return { recovered: false, status: 'UNAVAILABLE' };
        }

        const previousUrl = session.url;
        this.applyStreamResponse(
          session,
          response.stream.url,
          response.stream.expiresAt,
          response.stream.renewAfter
        );

        return {
          recovered: true,
          status: 'ACTIVE',
          url: response.stream.url,
          urlChanged: previousUrl !== response.stream.url,
          seekToSeconds,
        };
      } catch (error) {
        if (session.disposed || this.sessions.get(sessionId) !== session) {
          return { recovered: false, status: 'STOPPED' };
        }
        session.lastError = error;
        const terminal = classifyTerminalStatus(error);
        if (terminal) {
          this.markTerminal(session, terminal, error);
          return { recovered: false, status: terminal, error };
        }
      }
    }

    return { recovered: false, status: 'STOPPED' };
  }

  async stop(sessionId: string): Promise<void> {
    const session = this.sessions.get(sessionId);
    if (!session) {
      return;
    }
    this.sessions.delete(sessionId);
    this.clearSessionInternals(session);
    session.status = 'STOPPED';
    session.onStateChange?.(toSnapshot(session));

    await clearMediaPlaybackBounded(session.mediaId);
  }

  async stopAll(): Promise<void> {
    const sessionIds = Array.from(this.sessions.keys());
    if (sessionIds.length === 0) {
      return;
    }
    await Promise.allSettled(sessionIds.map((id) => this.stop(id)));
  }

  private applyStreamResponse(
    session: InternalSession,
    nextUrl: string,
    expiresAt: string,
    renewAfter: string
  ): void {
    const previousUrl = session.url;
    session.url = nextUrl;
    session.expiresAt = expiresAt;
    session.renewAfter = renewAfter;
    session.status = 'ACTIVE';
    session.lastError = undefined;

    const snapshot = toSnapshot(session);
    session.onStateChange?.(snapshot);
    if (previousUrl !== nextUrl) {
      session.onUrlChange?.(nextUrl, snapshot);
    }

    this.scheduleRenewal(session);
  }

  private scheduleRenewal(session: InternalSession): void {
    if (session.renewTimer !== null) {
      clearTimeout(session.renewTimer);
      session.renewTimer = null;
    }
    if (session.disposed || this.sessions.get(session.sessionId) !== session) {
      return;
    }

    const delayMs = computeRenewDelayMs(
      session.renewAfter,
      session.expiresAt,
      session.now()
    );
    if (delayMs === null) {
      return;
    }

    session.renewTimer = setTimeout(() => {
      session.renewTimer = null;
      void this.renew(session);
    }, delayMs);
  }

  private async renew(session: InternalSession): Promise<void> {
    if (session.disposed || this.sessions.get(session.sessionId) !== session) {
      return;
    }

    try {
      const response = await session.fetchPlayback();
      if (session.disposed || this.sessions.get(session.sessionId) !== session) {
        return;
      }
      if (response.sourceType === 'UPLOAD') {
        this.applyStreamResponse(
          session,
          response.stream.url,
          response.stream.expiresAt,
          response.stream.renewAfter
        );
      }
    } catch (error) {
      if (session.disposed || this.sessions.get(session.sessionId) !== session) {
        return;
      }
      session.lastError = error;
      const terminal = classifyTerminalStatus(error);
      if (terminal) {
        this.markTerminal(session, terminal, error);
      }
    }
  }

  private markTerminal(
    session: InternalSession,
    status: 'UNAVAILABLE' | 'FORBIDDEN' | 'RETRY_EXHAUSTED',
    error: unknown
  ): void {
    if (session.renewTimer !== null) {
      clearTimeout(session.renewTimer);
      session.renewTimer = null;
    }
    session.status = status;
    session.lastError = error;
    session.onStateChange?.(toSnapshot(session));
    session.onTerminalError?.(status, error);
  }

  private clearSessionInternals(session: InternalSession): void {
    session.disposed = true;
    if (session.renewTimer !== null) {
      clearTimeout(session.renewTimer);
      session.renewTimer = null;
    }
    session.abortController.abort();
  }

  private disposeSessionTimers(sessionId: string): void {
    const existing = this.sessions.get(sessionId);
    if (existing) {
      this.clearSessionInternals(existing);
      this.sessions.delete(sessionId);
    }
  }
}

export const playbackRegistry = new PlaybackSessionManager();
