import { apiRequest, getApiBaseUrl } from './client';
import { getStoredToken } from './tokenStorage';
import {
  ApiClientError,
  CatalogEntry,
  ExerciseAttemptSummary,
  ExerciseInProgressAttempt,
  ExerciseSubmitRequest,
  ExerciseSubmittedAttempt,
  LessonDetail,
  LessonSourceType,
  LessonTranscript,
  PageResult,
  UploadPlaybackResponse,
} from './types';

export const LISTENING_CONTENT_BASE = '/ms/v1/contents/listening';
export const LISTENING_INTERACTION_BASE = '/api/v1/interactions/listening';

export interface ListCatalogParams {
  q?: string;
  level?: string;
  source?: LessonSourceType;
  page?: number;
}

export async function listListeningCatalog(
  params: ListCatalogParams = {}
): Promise<PageResult<CatalogEntry>> {
  const query = new URLSearchParams();
  if (params.q && params.q.trim().length > 0) query.set('q', params.q.trim());
  if (params.level) query.set('level', params.level);
  if (params.source) query.set('source', params.source);
  if (params.page !== undefined) query.set('page', String(params.page));
  const qs = query.toString();
  return apiRequest<PageResult<CatalogEntry>>(
    `${LISTENING_CONTENT_BASE}/lessons${qs ? `?${qs}` : ''}`
  );
}

export async function getListeningLesson(lessonId: string): Promise<LessonDetail> {
  return apiRequest<LessonDetail>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}`
  );
}

export async function getListeningTranscript(
  lessonId: string
): Promise<LessonTranscript> {
  return apiRequest<LessonTranscript>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/transcript`
  );
}

export function resolveStreamUrl(rawUrl: string, baseUrl: string): string {
  if (/^https?:\/\//i.test(rawUrl)) {
    return rawUrl;
  }
  if (!baseUrl) {
    return rawUrl;
  }
  return `${baseUrl}${rawUrl.startsWith('/') ? rawUrl : `/${rawUrl}`}`;
}

export function extractCookieHeader(setCookieRaw: string | null): string | undefined {
  if (!setCookieRaw) return undefined;
  const pairs: string[] = [];
  // Split multiple Set-Cookie values while ignoring commas inside Expires=Wed, ...
  const parts = setCookieRaw.split(/,\s*(?=[^;,\s]+=)/);
  for (const part of parts) {
    const firstSegment = part.split(';')[0]?.trim();
    if (firstSegment && firstSegment.includes('=')) {
      pairs.push(firstSegment);
    }
  }
  return pairs.length > 0 ? pairs.join('; ') : undefined;
}

/**
 * Starts playback for an UPLOAD (MP4) lesson.
 * Must NEVER be called for YOUTUBE lessons.
 */
export async function startLessonPlayback(
  lessonId: string
): Promise<UploadPlaybackResponse> {
  const baseUrl = getApiBaseUrl();
  const url = `${baseUrl}${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/playback`;
  const token = await getStoredToken();
  const headers = new Headers();
  if (token) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  let response: Response;
  try {
    response = await fetch(url, {
      method: 'POST',
      headers,
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiClientError(0, {
      code: 'NETWORK_ERROR',
      message: 'Không thể kết nối tới máy chủ phát video.',
    });
  }

  if (!response.ok) {
    let code = `HTTP_${response.status}`;
    let message = 'Không thể khởi tạo phiên phát video.';
    try {
      const json = (await response.json()) as { code?: string; message?: string };
      if (json?.code) code = json.code;
      if (json?.message) message = json.message;
    } catch {
      // Ignore non-JSON body
    }
    throw new ApiClientError(response.status, { code, message });
  }

  const data = (await response.json()) as UploadPlaybackResponse;
  const cookieHeader = extractCookieHeader(response.headers?.get?.('set-cookie') ?? null);
  const resolvedUrl = data.stream?.url
    ? resolveStreamUrl(data.stream.url, baseUrl)
    : data.stream?.url;

  return {
    ...data,
    stream: data.stream ? { ...data.stream, url: resolvedUrl } : data.stream,
    ...(cookieHeader ? { cookieHeader } : {}),
  };
}

export async function startExerciseAttempt(
  lessonId: string
): Promise<ExerciseInProgressAttempt> {
  return apiRequest<ExerciseInProgressAttempt>(
    `${LISTENING_INTERACTION_BASE}/exercises/lessons/${encodeURIComponent(lessonId)}/attempts`,
    {
      method: 'POST',
      cache: 'no-store',
    }
  );
}

export async function submitExerciseAttempt(
  attemptId: string,
  input: ExerciseSubmitRequest
): Promise<ExerciseAttemptSummary> {
  return apiRequest<ExerciseAttemptSummary>(
    `${LISTENING_INTERACTION_BASE}/exercises/attempts/${encodeURIComponent(attemptId)}/submit`,
    {
      method: 'POST',
      cache: 'no-store',
      body: JSON.stringify(input),
    }
  );
}

export async function getExerciseAttempt(
  attemptId: string
): Promise<ExerciseSubmittedAttempt> {
  return apiRequest<ExerciseSubmittedAttempt>(
    `${LISTENING_INTERACTION_BASE}/exercises/attempts/${encodeURIComponent(attemptId)}`,
    {
      cache: 'no-store',
    }
  );
}

export function mapListeningError(error: unknown): string {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
    }
    if (error.status === 404 || error.code === 'NOT_FOUND') {
      return 'Bài nghe hoặc bài tập không còn tồn tại.';
    }
    if (error.status === 503 || error.code === 'DEPENDENCY_UNAVAILABLE') {
      return 'Dịch vụ tạm thời gián đoạn. Vui lòng thử lại sau.';
    }
    switch (error.code) {
      case 'LESSON_UNAVAILABLE':
        return 'Bài nghe này hiện không còn khả dụng.';
      case 'MEDIA_UNAVAILABLE':
        return 'Video của bài nghe hiện không còn khả dụng.';
      case 'PLAYBACK_CREDENTIAL_INVALID':
      case 'PLAYBACK_EXPIRED':
        return 'Phiên phát video đã hết hạn. Vui lòng tải lại.';
      case 'QUOTA_EXCEEDED':
      case 'LIMIT_REACHED':
        return 'Bạn đã đạt giới hạn lượt phát hoặc bài tập.';
      case 'FORBIDDEN':
        return 'Bạn không có quyền truy cập nội dung này.';
      case 'INVALID_STATE':
      case 'STALE_VERSION':
        return 'Trạng thái bài tập đã thay đổi. Vui lòng tải lại.';
      default:
        return error.message || 'Đã xảy ra lỗi. Vui lòng thử lại.';
    }
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return 'Đã xảy ra lỗi không xác định.';
}
