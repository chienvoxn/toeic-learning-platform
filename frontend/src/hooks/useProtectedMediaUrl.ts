import { useState, useEffect, useCallback } from 'react';
import {
  loadProtectedMedia,
  syncProtectedMediaUserKey,
  acquireProtectedMediaRef,
  releaseProtectedMediaRef,
  PROTECTED_MEDIA_ERROR_MESSAGE,
} from '@/lib/protected-media';

export type ProtectedMediaStatus = 'idle' | 'loading' | 'ready' | 'error';

export interface UseProtectedMediaUrlOptions {
  userKey?: string | null;
  enabled?: boolean;
  scopeKey?: string | null;
  errorMessage?: string;
}

export interface UseProtectedMediaUrlResult {
  url: string | null;
  status: ProtectedMediaStatus;
  error?: string;
  retry: () => void;
}

export function useProtectedMediaUrl(
  src: string | null | undefined,
  options: UseProtectedMediaUrlOptions = {}
): UseProtectedMediaUrlResult {
  const {
    userKey = null,
    enabled = true,
    scopeKey = null,
    errorMessage = PROTECTED_MEDIA_ERROR_MESSAGE,
  } = options;

  const [url, setUrl] = useState<string | null>(() => (!enabled && src ? src : null));
  const [status, setStatus] = useState<ProtectedMediaStatus>(() =>
    !src ? 'idle' : !enabled ? 'ready' : 'loading'
  );
  const [error, setError] = useState<string | undefined>(undefined);
  const [retrySeq, setRetrySeq] = useState(0);

  const retry = useCallback(() => {
    setRetrySeq((prev) => prev + 1);
  }, []);

  useEffect(() => {
    syncProtectedMediaUserKey(userKey);
  }, [userKey]);

  useEffect(() => {
    if (!src || !src.trim()) {
      setUrl(null);
      setStatus('idle');
      setError(undefined);
      return;
    }

    if (!enabled) {
      setUrl(src);
      setStatus('ready');
      setError(undefined);
      return;
    }

    let cancelled = false;
    let acquired = false;
    const controller = new AbortController();

    setUrl(null);
    setStatus('loading');
    setError(undefined);

    loadProtectedMedia(src, userKey, controller.signal)
      .then((objectUrl) => {
        if (cancelled || controller.signal.aborted) return;
        acquireProtectedMediaRef(userKey, src);
        acquired = true;
        setUrl(objectUrl);
        setStatus('ready');
        setError(undefined);
      })
      .catch((err: unknown) => {
        if (cancelled || controller.signal.aborted) return;
        if (err instanceof DOMException && err.name === 'AbortError') return;
        setUrl(null);
        setStatus('error');
        setError(errorMessage);
      });

    return () => {
      cancelled = true;
      controller.abort();
      if (acquired) {
        releaseProtectedMediaRef(userKey, src);
      }
    };
  }, [src, userKey, enabled, scopeKey, errorMessage, retrySeq]);

  return { url, status, error, retry };
}
