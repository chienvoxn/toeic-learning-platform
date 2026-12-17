import { useCallback, useEffect, useRef, useState } from 'react';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import type { AttemptView, ExamProgress } from '@/types/attempt';

type Draft = { baseRevision: number; progress: ExamProgress };
type SyncStatus = 'idle' | 'offline' | 'conflict';
type Session = {
  attemptId: string;
  current: ExamProgress | null;
  acknowledged: ExamProgress | null;
  pending: Map<number, Promise<void>>;
  conflict: boolean;
  progressClock: number | null;
  snapshot: { position: number | undefined; elapsedSeconds: number };
};

const key = (attemptId: string) => `toeic-exam-progress:${attemptId}`;
const revision = (progress: ExamProgress | null) => progress?.clientRevision ?? 0;

function readDraft(attemptId: string): Draft | null {
  try {
    return JSON.parse(localStorage.getItem(key(attemptId)) ?? 'null') as Draft | null;
  } catch {
    return null;
  }
}

function persistDraft(attemptId: string, draft: Draft | null) {
  try {
    if (draft) localStorage.setItem(key(attemptId), JSON.stringify(draft));
    else localStorage.removeItem(key(attemptId));
  } catch {
    // The active session can still retry in memory.
  }
}

export function getResumeProgress(attempt: AttemptView): ExamProgress | null {
  const server = attempt.progress ?? null;
  const draft = readDraft(attempt.id);
  if (draft?.baseRevision === revision(server) &&
      Number.isSafeInteger(draft.progress?.clientRevision) &&
      draft.progress.clientRevision > revision(server) &&
      Number.isInteger(draft.progress.elapsedSeconds) &&
      draft.progress.elapsedSeconds >= (server?.elapsedSeconds ?? 0) &&
      draft.progress.elapsedSeconds <= (attempt.durationMinutes ? attempt.durationMinutes * 60 : 86400) &&
      attempt.questions.some((question) => question.position === draft.progress.currentPosition)) {
    return draft.progress;
  }
  return server;
}

export function useExamProgress(
  attemptId: string | undefined,
  position: number | undefined,
  elapsedSeconds: number,
  restored: ExamProgress | null,
  server: ExamProgress | null,
  gradedAttemptId?: string,
  structured = false,
) {
  const [status, setStatus] = useState<SyncStatus>('idle');
  const active = useRef<Session | null>(null);
  const latest = useRef({ position, restored, server, gradedAttemptId });
  latest.current = { position, restored, server, gradedAttemptId };

  const save = useCallback(async (session: Session, keepalive: boolean): Promise<void | 'waiting'> => {
    if (session.conflict) return;
    const { position, elapsedSeconds } = session.snapshot;
    if (position == null) return;
    const current = session.current;
    const elapsed = Math.max(current?.elapsedSeconds ?? 0, elapsedSeconds);
    if (!current || current.currentPosition !== position || current.elapsedSeconds !== elapsed) {
      session.current = {
        currentPosition: position,
        elapsedSeconds: elapsed,
        clientRevision: revision(current) + 1,
      };
    }
    const progress = session.current;
    if (!progress || revision(progress) <= revision(session.acknowledged)) return;
    const attempt = session.attemptId;
    persistDraft(attempt, { baseRevision: revision(session.acknowledged), progress });
    const pending = session.pending.get(progress.clientRevision);
    if (pending) return pending;
    if (!keepalive && session.pending.size > 0) return;
    if (session.progressClock !== null) {
      if (session.pending.size > 0) {
        if (keepalive) {
          await Promise.all(session.pending.values());
          return save(session, true);
        }
        return;
      }
      // Anchor at the observed server checkpoint using monotonic time. Round
      // up for the timer's whole-second phase, within Assessment's 2s tolerance.
      const available = Math.ceil((performance.now() - session.progressClock) / 1000);
      if (progress.elapsedSeconds > (session.acknowledged?.elapsedSeconds ?? 0) + available) {
        return 'waiting';
      }
    }
    const request = persistProgress(progress);
    session.pending.set(progress.clientRevision, request);
    return request;

    async function persistProgress(progress: ExamProgress) {
      try {
        const saved = await apiRequest<ExamProgress>(`/ms/v1/attempts/${attempt}/progress`, {
          method: 'PUT',
          keepalive: true,
          body: JSON.stringify(progress),
        });
        if (revision(saved) < revision(session.acknowledged)) return;
        if (saved.clientRevision > revision(session.current) ||
            (saved.clientRevision === progress.clientRevision &&
              (saved.currentPosition !== progress.currentPosition || saved.elapsedSeconds !== progress.elapsedSeconds))) {
          session.conflict = true;
          if (readDraft(attempt)?.progress.clientRevision === revision(session.current)) persistDraft(attempt, null);
          if (active.current === session) setStatus('conflict');
          return;
        }
        session.acknowledged = saved;
        if (session.progressClock !== null) session.progressClock = performance.now();
        const draft = readDraft(attempt);
        if (draft?.progress.clientRevision === saved.clientRevision &&
            draft.progress.currentPosition === saved.currentPosition &&
            draft.progress.elapsedSeconds === saved.elapsedSeconds) {
          persistDraft(attempt, null);
        } else if (draft && draft.progress.clientRevision === revision(session.current) &&
            draft.baseRevision < saved.clientRevision) {
          persistDraft(attempt, { ...draft, baseRevision: saved.clientRevision });
        }
        if (active.current === session) setStatus('idle');
      } catch (error: unknown) {
        const terminal = error instanceof ApiError &&
          ([404, 409].includes(error.status) || (error.status === 422 && session.progressClock === null));
        if (terminal) session.conflict = true;
        if (active.current === session) setStatus(terminal ? 'conflict' : 'offline');
      } finally {
        session.pending.delete(progress.clientRevision);
      }
    }
  }, []);

  const flush = useCallback((keepalive = false) => {
    if (active.current) return save(active.current, keepalive);
  }, [save]);

  useEffect(() => {
    if (attemptId && active.current?.attemptId === attemptId) {
      active.current.snapshot = { position, elapsedSeconds };
    }
  }, [attemptId, position, elapsedSeconds]);

  useEffect(() => {
    if (!attemptId) return;
    const initial = latest.current;
    // A restored offline draft already accrued this time before the page loaded.
    const restoredLead = Math.max(0,
      (initial.restored?.elapsedSeconds ?? 0) - (initial.server?.elapsedSeconds ?? 0));
    const session: Session = {
      attemptId,
      current: initial.restored,
      acknowledged: initial.server,
      pending: new Map(),
      conflict: false,
      progressClock: structured ? performance.now() - restoredLead * 1000 : null,
      snapshot: { position: initial.position, elapsedSeconds: initial.restored?.elapsedSeconds ?? 0 },
    };
    active.current = session;
    setStatus('idle');
    const sync = () => void save(session, false);
    const leave = () => void save(session, true);
    const handleVisibility = () => {
      if (document.visibilityState === 'hidden') leave();
    };
    const interval = window.setInterval(sync, 8000);
    window.addEventListener('online', sync);
    window.addEventListener('pagehide', leave);
    document.addEventListener('visibilitychange', handleVisibility);
    return () => {
      if (latest.current.gradedAttemptId === attemptId) {
        persistDraft(attemptId, null);
      } else {
        leave();
      }
      active.current = null;
      window.clearInterval(interval);
      window.removeEventListener('online', sync);
      window.removeEventListener('pagehide', leave);
      document.removeEventListener('visibilitychange', handleVisibility);
    };
  }, [attemptId, save, structured]);

  const stop = useCallback(() => {
    const session = active.current;
    if (!session) return;
    session.conflict = true;
    persistDraft(session.attemptId, null);
  }, []);

  return { flush, stop, status };
}
