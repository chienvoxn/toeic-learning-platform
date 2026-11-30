import {
  deleteMedia,
  getMedia,
  getQuota,
  LISTENING_CONTENT_BASE,
  reserveUpload,
} from '@/api/listening';
import { getAuthToken } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import {
  MediaStatus,
  MediaUploadResult,
  UploadReservation,
} from '@/types/listening';
import { preflightMp4, type Mp4PreflightResult } from '@/features/listening/mp4Preflight';

const RECONCILE_BACKOFF_MS = [1000, 2000, 4000] as const;

export class NetworkError extends Error {
  constructor(message: string = 'Lỗi kết nối mạng hoặc hết thời gian chờ.') {
    super(message);
    this.name = 'NetworkError';
  }
}

export function createAbortError(message: string = 'Đã hủy tải lên.'): Error {
  if (typeof DOMException !== 'undefined') {
    return new DOMException(message, 'AbortError');
  }
  const err = new Error(message);
  err.name = 'AbortError';
  return err;
}

export function isAbortError(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    (error as { name?: unknown }).name === 'AbortError'
  );
}

export interface UploadContentProgress {
  loaded: number;
  total: number;
  percent: number;
}

export interface UploadMediaContentOptions {
  uploadUrl?: string;
  onProgress?: (progress: UploadContentProgress) => void;
  signal?: AbortSignal;
  timeoutMs?: number;
}

function resolveUploadUrl(mediaId: string, uploadUrl?: string): string {
  if (!uploadUrl) {
    return `${LISTENING_CONTENT_BASE}/media/uploads/${encodeURIComponent(mediaId)}/content`;
  }
  // Never pass auth tokens in query strings
  const qIndex = uploadUrl.indexOf('?');
  return qIndex >= 0 ? uploadUrl.slice(0, qIndex) : uploadUrl;
}

function parseJsonSafe(rawText: string): unknown {
  if (!rawText) {
    return null;
  }
  try {
    return JSON.parse(rawText) as unknown;
  } catch {
    return null;
  }
}

export function uploadMediaContent(
  mediaId: string,
  file: File,
  options: UploadMediaContentOptions = {}
): Promise<MediaUploadResult> {
  const { uploadUrl, onProgress, signal, timeoutMs } = options;

  if (signal?.aborted) {
    return Promise.reject(createAbortError());
  }

  const targetUrl = resolveUploadUrl(mediaId, uploadUrl);

  return new Promise<MediaUploadResult>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    let settled = false;

    const cleanup = () => {
      if (signal) {
        signal.removeEventListener('abort', onAbortSignal);
      }
    };

    const fail = (error: unknown) => {
      if (settled) return;
      settled = true;
      cleanup();
      reject(error);
    };

    const succeed = (result: MediaUploadResult) => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve(result);
    };

    const onAbortSignal = () => {
      xhr.abort();
      fail(createAbortError());
    };

    if (signal) {
      signal.addEventListener('abort', onAbortSignal, { once: true });
    }

    xhr.open('PUT', targetUrl, true);
    if (timeoutMs && timeoutMs > 0) {
      xhr.timeout = timeoutMs;
    }

    const token = getAuthToken();
    if (token) {
      xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    }
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');

    xhr.upload.onprogress = (event) => {
      if (!onProgress) return;
      const total = event.lengthComputable && event.total > 0 ? event.total : file.size;
      const loaded = event.loaded;
      const percent = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0;
      onProgress({ loaded, total, percent });
    };

    xhr.onabort = () => {
      fail(createAbortError());
    };

    xhr.onerror = () => {
      fail(new NetworkError('Mất kết nối mạng trong quá trình tải lên.'));
    };

    xhr.ontimeout = () => {
      fail(new NetworkError('Quá thời gian chờ khi tải tệp lên máy chủ.'));
    };

    xhr.onload = () => {
      const parsed = parseJsonSafe(xhr.responseText);

      if (xhr.status >= 200 && xhr.status < 300) {
        if (parsed && typeof parsed === 'object' && 'mediaId' in parsed) {
          succeed(parsed as MediaUploadResult);
          return;
        }
        fail(new ApiError(xhr.status, 'Phản hồi hoàn tất tải lên không hợp lệ.', parsed));
        return;
      }

      let message = `Lỗi tải lên (${xhr.status})`;
      if (
        parsed &&
        typeof parsed === 'object' &&
        'message' in parsed &&
        typeof (parsed as { message?: unknown }).message === 'string'
      ) {
        message = (parsed as { message: string }).message;
      }
      fail(new ApiError(xhr.status, message, parsed ?? (xhr.responseText || null)));
    };

    xhr.send(file);
  });
}

function waitWithSignal(ms: number, signal?: AbortSignal): Promise<void> {
  if (signal?.aborted) {
    return Promise.reject(createAbortError());
  }
  return new Promise<void>((resolve, reject) => {
    const timer = setTimeout(() => {
      if (signal) {
        signal.removeEventListener('abort', onAbort);
      }
      resolve();
    }, ms);

    const onAbort = () => {
      clearTimeout(timer);
      reject(createAbortError());
    };

    if (signal) {
      signal.addEventListener('abort', onAbort, { once: true });
    }
  });
}

export type ReconcileResult =
  | { outcome: 'READY'; media: MediaStatus }
  | { outcome: 'RETRY_FROM_ZERO'; media: MediaStatus };

export interface ReconcileOptions {
  signal?: AbortSignal;
  backoffMs?: readonly number[];
}

function errorFromTerminalMedia(media: MediaStatus): ApiError {
  if (media.status === 'REJECTED') {
    if (media.rejectReason === 'SIZE_MISMATCH') {
      return new ApiError(400, 'Kích thước tệp không khớp.', {
        code: 'SIZE_MISMATCH',
        message: 'Upload size mismatch',
        details: { status: media.status, rejectReason: media.rejectReason },
      });
    }
    return new ApiError(415, 'Tệp MP4 không hợp lệ.', {
      code: 'INVALID_MP4',
      message: 'Invalid MP4 structure',
      details: media.rejectReason
        ? { reason: media.rejectReason, status: media.status }
        : { status: media.status },
    });
  }
  if (media.status === 'EXPIRED') {
    return new ApiError(410, 'Phiên đặt chỗ tải lên đã hết hạn.', {
      code: 'RESERVATION_EXPIRED',
      message: 'Upload reservation has expired',
      details: { status: media.status },
    });
  }
  return new ApiError(410, 'Media không còn khả dụng.', {
    code: 'MEDIA_UNAVAILABLE',
    message: 'Media is no longer available',
    details: { status: media.status },
  });
}

export async function reconcileUpload(
  mediaId: string,
  options: ReconcileOptions = {}
): Promise<ReconcileResult> {
  const backoff = options.backoffMs ?? RECONCILE_BACKOFF_MS;
  let lastError: unknown = new NetworkError('Không thể đối soát trạng thái tải lên.');

  for (let attempt = 0; attempt < backoff.length; attempt += 1) {
    await waitWithSignal(backoff[attempt], options.signal);

    try {
      const media = await getMedia(mediaId);
      if (media.status === 'READY') {
        return { outcome: 'READY', media };
      }
      if (media.status === 'RESERVED') {
        return { outcome: 'RETRY_FROM_ZERO', media };
      }
      if (media.status === 'UPLOADING') {
        lastError = new ApiError(409, 'Tải lên vẫn đang được xử lý.', {
          code: 'UPLOAD_IN_PROGRESS',
          message: 'Upload is still in progress',
          details: { status: media.status },
        });
        continue;
      }
      throw errorFromTerminalMedia(media);
    } catch (error) {
      if (error instanceof ApiError) {
        if (error.status >= 500 || error.status === 429) {
          lastError = error;
          continue;
        }
        throw error;
      }
      lastError = error;
    }
  }

  throw lastError;
}

export interface UploadVideoHooks {
  maxFileBytes?: number;
  runPreflight?: boolean;
  preflightFn?: (file: File) => Promise<Mp4PreflightResult>;
  onPreflight?: (result: Mp4PreflightResult) => void;
  onReserved?: (reservation: UploadReservation) => void;
  onProgress?: (progress: UploadContentProgress) => void;
  signal?: AbortSignal;
  timeoutMs?: number;
  reconcileBackoffMs?: readonly number[];
  maxNetworkRetries?: number;
}

function isMp4FileName(name: string): boolean {
  return name.trim().toLowerCase().endsWith('.mp4');
}

function normalizeUploadContentType(file: File): string {
  return file.type.toLowerCase() === 'video/mp4' ? 'video/mp4' : 'application/octet-stream';
}

export async function uploadVideo(
  file: File,
  hooks: UploadVideoHooks = {}
): Promise<MediaUploadResult> {
  if (!isMp4FileName(file.name) || file.size <= 0) {
    throw new ApiError(415, 'Chỉ hỗ trợ tệp video .mp4 hợp lệ.', {
      code: 'UNSUPPORTED_MEDIA_TYPE',
      message: 'Only non-empty .mp4 files are supported',
      details: { fileName: file.name },
    });
  }

  const maxFileBytes =
    hooks.maxFileBytes !== undefined ? hooks.maxFileBytes : (await getQuota()).limits.maxFileBytes;

  if (file.size > maxFileBytes) {
    throw new ApiError(413, 'Kích thước tệp vượt quá giới hạn tối đa.', {
      code: 'FILE_TOO_LARGE',
      message: 'File exceeds maxFileBytes',
      details: { sizeBytes: file.size, maxFileBytes },
    });
  }

  if (hooks.signal?.aborted) {
    throw createAbortError();
  }

  if (hooks.runPreflight) {
    const preflightRunner = hooks.preflightFn ?? preflightMp4;
    const preflightResult = await preflightRunner(file);
    hooks.onPreflight?.(preflightResult);
    if (hooks.signal?.aborted) {
      throw createAbortError();
    }
  }

  const reservation = await reserveUpload({
    fileName: file.name,
    sizeBytes: file.size,
    contentType: normalizeUploadContentType(file),
  });
  hooks.onReserved?.(reservation);

  const cleanupOnAbort = async () => {
    try {
      await deleteMedia(reservation.mediaId);
    } catch {
      // Best-effort cleanup so cancelled upload leaves no dangling reservation
    }
  };

  if (hooks.signal?.aborted) {
    await cleanupOnAbort();
    throw createAbortError();
  }

  const maxNetworkRetries = hooks.maxNetworkRetries ?? 1;
  let retriesUsed = 0;

  while (true) {
    try {
      return await uploadMediaContent(reservation.mediaId, file, {
        uploadUrl: reservation.uploadUrl,
        onProgress: hooks.onProgress,
        signal: hooks.signal,
        timeoutMs: hooks.timeoutMs,
      });
    } catch (error) {
      if (isAbortError(error)) {
        await cleanupOnAbort();
        throw error;
      }

      if (error instanceof NetworkError) {
        let reconciled: ReconcileResult;
        try {
          reconciled = await reconcileUpload(reservation.mediaId, {
            signal: hooks.signal,
            backoffMs: hooks.reconcileBackoffMs,
          });
        } catch (reconcileError) {
          if (isAbortError(reconcileError)) {
            await cleanupOnAbort();
          }
          throw reconcileError;
        }

        if (reconciled.outcome === 'READY') {
          return {
            mediaId: reconciled.media.mediaId,
            status: 'READY',
            sizeBytes: reconciled.media.sizeBytes ?? file.size,
            faststart: Boolean(reconciled.media.faststart),
            warnings: reconciled.media.faststart === false ? ['NOT_FASTSTART'] : [],
          };
        }

        if (retriesUsed < maxNetworkRetries) {
          retriesUsed += 1;
          continue;
        }
      }

      throw error;
    }
  }
}
