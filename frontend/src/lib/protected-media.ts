import { getAuthToken } from '@/lib/api-client';

export const MEDIA_BLOB_MAX_BYTES = 20 * 1024 * 1024 + 1024; // 20 MiB + 1 KiB tolerance
export const MEDIA_LRU_MAX_ENTRIES = 3;
export const MEDIA_LRU_MAX_BYTES = 60 * 1024 * 1024; // 60 MiB
export const MEDIA_MAX_CONCURRENT = 2;

export const PROTECTED_MEDIA_ERROR_MESSAGE = 'Không tải được nội dung media.';

interface CacheEntry {
  key: string;
  userKey: string;
  src: string;
  objectUrl: string;
  sizeBytes: number;
  refCount: number;
}

interface QueueItem {
  run: () => void;
  signal?: AbortSignal;
}

const lruCache = new Map<string, CacheEntry>();
let lruTotalBytes = 0;
let activeUserKey: string | null = null;

let inFlightCount = 0;
const requestQueue: QueueItem[] = [];
const activeControllers = new Map<AbortController, string>();

/**
 * Checks whether a URL is a relative system path or same-origin URL.
 * Never send Authorization headers to external origins.
 */
export function isSameOriginSystemPath(src: string): boolean {
  const trimmed = src.trim();
  if (!trimmed) return false;
  if (trimmed.startsWith('/') && !trimmed.startsWith('//')) {
    return true;
  }
  try {
    if (typeof window !== 'undefined' && window.location?.origin) {
      const parsed = new URL(trimmed, window.location.origin);
      return parsed.origin === window.location.origin;
    }
  } catch {
    return false;
  }
  return false;
}

function makeCacheKey(userKey: string, src: string): string {
  return `${userKey}::${src}`;
}

function evictEntry(entry: CacheEntry): void {
  lruCache.delete(entry.key);
  lruTotalBytes = Math.max(0, lruTotalBytes - entry.sizeBytes);
  try {
    URL.revokeObjectURL(entry.objectUrl);
  } catch {
    // Ignore revoke errors in non-browser environments
  }
}

function ensureLruCapacity(incomingBytes: number): void {
  for (const [key, entry] of lruCache.entries()) {
    const overCount = lruCache.size + (incomingBytes > 0 ? 1 : 0) > MEDIA_LRU_MAX_ENTRIES;
    const overBytes = lruTotalBytes + incomingBytes > MEDIA_LRU_MAX_BYTES;
    if (!overCount && !overBytes) break;
    if (entry.refCount <= 0) {
      evictEntry(entry);
    } else if (!lruCache.has(key)) {
      lruCache.delete(key);
    }
  }
}

/**
 * Clears all cached Object URLs, revokes them, and aborts all in-flight media requests.
 * Must be called on logout or account switch.
 */
export function clearProtectedMediaCache(): void {
  for (const [controller] of activeControllers) {
    try {
      controller.abort();
    } catch {
      // Ignore
    }
  }
  activeControllers.clear();

  for (const entry of lruCache.values()) {
    try {
      URL.revokeObjectURL(entry.objectUrl);
    } catch {
      // Ignore
    }
  }
  lruCache.clear();
  lruTotalBytes = 0;
}

export function acquireProtectedMediaRef(
  userKey: string | null | undefined,
  src: string
): void {
  const normalized = userKey ? String(userKey) : 'anonymous';
  const entry = lruCache.get(makeCacheKey(normalized, src));
  if (entry) {
    entry.refCount += 1;
  }
}

export function releaseProtectedMediaRef(
  userKey: string | null | undefined,
  src: string
): void {
  const normalized = userKey ? String(userKey) : 'anonymous';
  const entry = lruCache.get(makeCacheKey(normalized, src));
  if (entry) {
    entry.refCount = Math.max(0, entry.refCount - 1);
    if (entry.refCount === 0) {
      ensureLruCapacity(0);
    }
  }
}

export function evictProtectedMediaEntry(
  userKey: string | null | undefined,
  src: string
): void {
  const normalized = userKey ? String(userKey) : 'anonymous';
  const cacheKey = makeCacheKey(normalized, src);
  const existing = lruCache.get(cacheKey);
  if (existing) {
    evictEntry(existing);
  }
}

export function syncProtectedMediaUserKey(userKey: string | null | undefined): string {
  const normalized = userKey ? String(userKey) : 'anonymous';
  if (activeUserKey !== null && activeUserKey !== normalized) {
    clearProtectedMediaCache();
  }
  activeUserKey = normalized;
  return normalized;
}

export function getProtectedMediaCacheStats(): { count: number; totalBytes: number; activeUserKey: string | null } {
  return {
    count: lruCache.size,
    totalBytes: lruTotalBytes,
    activeUserKey,
  };
}

function drainQueue(): void {
  while (inFlightCount < MEDIA_MAX_CONCURRENT && requestQueue.length > 0) {
    const next = requestQueue.shift();
    if (!next) break;
    if (next.signal?.aborted) continue;
    next.run();
  }
}

function enqueue<T>(task: () => Promise<T>, signal?: AbortSignal): Promise<T> {
  if (signal?.aborted) {
    return Promise.reject(new DOMException('Aborted', 'AbortError'));
  }

  return new Promise<T>((resolve, reject) => {
    const run = () => {
      if (signal?.aborted) {
        reject(new DOMException('Aborted', 'AbortError'));
        drainQueue();
        return;
      }
      inFlightCount += 1;
      task()
        .then(resolve, reject)
        .finally(() => {
          inFlightCount = Math.max(0, inFlightCount - 1);
          drainQueue();
        });
    };

    if (inFlightCount < MEDIA_MAX_CONCURRENT) {
      run();
    } else {
      const item: QueueItem = { run, signal };
      requestQueue.push(item);
      if (signal) {
        signal.addEventListener(
          'abort',
          () => {
            const idx = requestQueue.indexOf(item);
            if (idx !== -1) {
              requestQueue.splice(idx, 1);
              reject(new DOMException('Aborted', 'AbortError'));
            }
          },
          { once: true }
        );
      }
    }
  });
}

async function readResponseAsBoundedBlob(response: Response): Promise<Blob> {
  const contentLengthHeader = response.headers?.get?.('content-length');
  if (contentLengthHeader) {
    const declaredLength = Number(contentLengthHeader);
    if (Number.isFinite(declaredLength) && declaredLength > MEDIA_BLOB_MAX_BYTES) {
      throw new Error('MEDIA_TOO_LARGE');
    }
  }

  const contentType = response.headers?.get?.('content-type') || 'application/octet-stream';

  if (response.body && typeof response.body.getReader === 'function') {
    const reader = response.body.getReader();
    const chunks: Uint8Array[] = [];
    let receivedBytes = 0;

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          receivedBytes += value.byteLength;
          if (receivedBytes > MEDIA_BLOB_MAX_BYTES) {
            await reader.cancel().catch(() => undefined);
            throw new Error('MEDIA_TOO_LARGE');
          }
          chunks.push(value);
        }
      }
    } finally {
      reader.releaseLock?.();
    }

    return new Blob(chunks as BlobPart[], { type: contentType });
  }

  const blob = await response.blob();
  if (blob.size > MEDIA_BLOB_MAX_BYTES) {
    throw new Error('MEDIA_TOO_LARGE');
  }
  return blob;
}

export async function loadProtectedMedia(
  src: string,
  userKey: string | null | undefined,
  externalSignal?: AbortSignal
): Promise<string> {
  const normalizedUserKey = syncProtectedMediaUserKey(userKey);
  const cacheKey = makeCacheKey(normalizedUserKey, src);

  const cached = lruCache.get(cacheKey);
  if (cached) {
    // Refresh LRU order
    lruCache.delete(cacheKey);
    lruCache.set(cacheKey, cached);
    return cached.objectUrl;
  }

  if (!isSameOriginSystemPath(src)) {
    throw new Error(PROTECTED_MEDIA_ERROR_MESSAGE);
  }

  return enqueue(async () => {
    // Re-check cache after waiting in queue
    const currentUserKey = syncProtectedMediaUserKey(userKey);
    if (currentUserKey !== normalizedUserKey) {
      throw new DOMException('Aborted', 'AbortError');
    }
    const rechecked = lruCache.get(cacheKey);
    if (rechecked) {
      lruCache.delete(cacheKey);
      lruCache.set(cacheKey, rechecked);
      return rechecked.objectUrl;
    }

    const controller = new AbortController();
    activeControllers.set(controller, normalizedUserKey);

    const onExternalAbort = () => controller.abort();
    if (externalSignal) {
      if (externalSignal.aborted) {
        activeControllers.delete(controller);
        throw new DOMException('Aborted', 'AbortError');
      }
      externalSignal.addEventListener('abort', onExternalAbort, { once: true });
    }

    try {
      const headers = new Headers();
      const token = getAuthToken();
      if (token) {
        headers.set('Authorization', `Bearer ${token}`);
      }

      const response = await fetch(src, {
        headers,
        signal: controller.signal,
      });

      if (!response.ok) {
        throw new Error(PROTECTED_MEDIA_ERROR_MESSAGE);
      }

      const blob = await readResponseAsBoundedBlob(response);

      if (controller.signal.aborted || activeUserKey !== normalizedUserKey) {
        throw new DOMException('Aborted', 'AbortError');
      }

      const objectUrl = URL.createObjectURL(blob);
      ensureLruCapacity(blob.size);
      lruCache.set(cacheKey, {
        key: cacheKey,
        userKey: normalizedUserKey,
        src,
        objectUrl,
        sizeBytes: blob.size,
        refCount: 0,
      });
      lruTotalBytes += blob.size;

      return objectUrl;
    } finally {
      activeControllers.delete(controller);
      if (externalSignal) {
        externalSignal.removeEventListener('abort', onExternalAbort);
      }
    }
  }, externalSignal);
}
