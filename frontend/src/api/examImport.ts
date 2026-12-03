import { apiRequest, getAuthToken } from '@/lib/api-client';
import { createAbortError, NetworkError } from '@/lib/upload';
import { ApiError } from '@/types/api';
import type { CommitResult, ImportJob, ImportJobDetail, OwnerPreview } from '@/types/examImport';

const base = '/ms/v1/contents/imports';
const jobUrl = (importId: string) => `${base}/${encodeURIComponent(importId)}`;

export class ExamUploadError extends ApiError {
  constructor(status: number, details: unknown, public readonly retryAfter: string | null) {
    super(status, 'Không thể tải gói đề thi.', details);
  }
}

export function uploadExamPackage(
  file: File,
  signal: AbortSignal,
  onProgress: (percent: number) => void,
): Promise<ImportJob> {
  if (signal.aborted) return Promise.reject(createAbortError());
  const form = new FormData();
  form.append('file', file);

  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const cleanup = () => {
      signal.removeEventListener('abort', abort);
      xhr.upload.onprogress = null;
      xhr.onload = xhr.onerror = xhr.ontimeout = xhr.onabort = null;
    };
    const fail = (error: unknown) => {
      cleanup();
      reject(error);
    };
    const abort = () => {
      cleanup();
      xhr.abort();
      reject(createAbortError());
    };

    xhr.open('POST', base);
    xhr.responseType = 'json';
    const token = getAuthToken();
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    xhr.upload.onprogress = ({ lengthComputable, loaded, total }) => {
      if (lengthComputable && total > 0) onProgress(Math.min(100, Math.round(loaded * 100 / total)));
    };
    xhr.onabort = () => fail(createAbortError());
    xhr.onerror = xhr.ontimeout = () => fail(new NetworkError());
    xhr.onload = () => {
      if ((xhr.status === 200 || xhr.status === 201) && xhr.response) {
        cleanup();
        resolve(xhr.response as ImportJob);
        return;
      }
      fail(new ExamUploadError(xhr.status, xhr.response, xhr.getResponseHeader('Retry-After')));
    };
    signal.addEventListener('abort', abort, { once: true });
    try {
      xhr.send(form);
    } catch (error) {
      fail(error);
    }
  });
}

export function getExamImport(importId: string, signal: AbortSignal) {
  return apiRequest<ImportJobDetail>(jobUrl(importId), { signal, cache: 'no-store' });
}

export function getExamImportPreview(importId: string, signal: AbortSignal, selection?: { quizKey: string; page: number }) {
  const params = selection ? `?${new URLSearchParams({ quizKey: selection.quizKey, page: String(selection.page) })}` : '';
  return apiRequest<OwnerPreview>(`${jobUrl(importId)}/preview${params}`, { signal, cache: 'no-store' });
}

export function commitExamImport(importId: string, signal: AbortSignal) {
  return apiRequest<CommitResult>(`${jobUrl(importId)}/commit`, {
    method: 'POST',
    body: '{}',
    signal,
    cache: 'no-store',
  });
}

export function cancelExamImport(importId: string, signal: AbortSignal) {
  return apiRequest<void>(jobUrl(importId), { method: 'DELETE', signal, cache: 'no-store' });
}
