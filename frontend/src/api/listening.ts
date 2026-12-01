import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import {
  CatalogEntry,
  CatalogLessonDetail,
  CreateLessonRequest,
  CreateListeningNoteRequest,
  LessonDetail,
  LessonLevel,
  LessonScope,
  LessonSourceType,
  LessonStatus,
  LessonSummary,
  LessonTopic,
  LessonTranscript,
  ListeningErrorBody,
  ListeningNote,
  ListeningProgress,
  MediaItem,
  MediaQuota,
  MediaStatus,
  PageResult,
  PlaybackResponse,
  PutListeningProgressRequest,
  PutTranscriptRequest,
  ReserveUploadRequest,
  UpdateLessonRequest,
  UpdateListeningNoteRequest,
  UploadReservation,
  AdminLessonItem,
  AdminLessonPage,
  AdminListLessonsParams,
  AdminStorageResponse,
  AdminTakedownRequest,
  UpdateUserQuotaRequest,
  UserUsageResponse,
} from '@/types/listening';

export const LISTENING_CONTENT_BASE = '/ms/v1/contents/listening';
export const LISTENING_INTERACTION_BASE = '/api/v1/interactions/listening';
export const MAX_LESSON_SUMMARIES_IDS = 50;

export interface ExtractedListeningError {
  status?: number;
  code?: string;
  message?: string;
  details?: Record<string, unknown> | null;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * Extracts structured `{ code, details }` payload from ApiError (`details` or `data`)
 * or raw listening error objects.
 */
export function extractListeningErrorPayload(error: unknown): ExtractedListeningError | null {
  if (!error || typeof error !== 'object') {
    return null;
  }

  const candidate = error as {
    status?: unknown;
    code?: unknown;
    message?: unknown;
    data?: unknown;
    details?: unknown;
  };

  const status = typeof candidate.status === 'number' ? candidate.status : undefined;
  const rawBody = candidate.data !== undefined ? candidate.data : candidate.details;

  if (isRecord(rawBody)) {
    const code =
      typeof rawBody.code === 'string'
        ? rawBody.code
        : typeof candidate.code === 'string'
          ? candidate.code
          : undefined;
    const message =
      typeof rawBody.message === 'string'
        ? rawBody.message
        : typeof candidate.message === 'string'
          ? candidate.message
          : undefined;
    const nestedDetails = isRecord(rawBody.details)
      ? rawBody.details
      : rawBody.details === null
        ? null
        : undefined;

    if (code !== undefined || nestedDetails !== undefined || message !== undefined) {
      return {
        status,
        code,
        message,
        details: nestedDetails ?? (code ? null : rawBody),
      };
    }
  }

  if (typeof candidate.code === 'string') {
    return {
      status,
      code: candidate.code,
      message: typeof candidate.message === 'string' ? candidate.message : undefined,
      details: isRecord(candidate.details) ? candidate.details : null,
    };
  }

  if (status !== undefined || typeof candidate.message === 'string') {
    return {
      status,
      message: typeof candidate.message === 'string' ? candidate.message : undefined,
    };
  }

  return null;
}

export function getListeningErrorCode(error: unknown): string | undefined {
  return extractListeningErrorPayload(error)?.code;
}

export function getListeningErrorDetails(
  error: unknown
): Record<string, unknown> | null | undefined {
  return extractListeningErrorPayload(error)?.details;
}

export function asListeningErrorBody(error: unknown): ListeningErrorBody | null {
  const payload = extractListeningErrorPayload(error);
  if (!payload?.code) {
    return null;
  }
  return {
    code: payload.code,
    message: payload.message ?? '',
    details: payload.details ?? null,
  };
}

// ============================================================================
// Content Service: Media & Quota (/ms/v1/contents/listening)
// ============================================================================

export async function getQuota(): Promise<MediaQuota> {
  return apiRequest<MediaQuota>(`${LISTENING_CONTENT_BASE}/quota`);
}

export async function reserveUpload(input: ReserveUploadRequest): Promise<UploadReservation> {
  return apiRequest<UploadReservation>(`${LISTENING_CONTENT_BASE}/media/uploads`, {
    method: 'POST',
    body: JSON.stringify(input),
  });
}

export async function getMedia(mediaId: string): Promise<MediaStatus> {
  return apiRequest<MediaStatus>(
    `${LISTENING_CONTENT_BASE}/media/${encodeURIComponent(mediaId)}`
  );
}

export async function deleteMedia(mediaId: string): Promise<void> {
  await apiRequest<void>(`${LISTENING_CONTENT_BASE}/media/${encodeURIComponent(mediaId)}`, {
    method: 'DELETE',
  });
}

export async function listMyMedia(page: number = 0): Promise<PageResult<MediaItem>> {
  const params = new URLSearchParams({ page: String(page) });
  return apiRequest<PageResult<MediaItem>>(
    `${LISTENING_CONTENT_BASE}/media/mine?${params.toString()}`
  );
}

export async function startMediaPlayback(mediaId: string): Promise<PlaybackResponse> {
  return apiRequest<PlaybackResponse>(
    `${LISTENING_CONTENT_BASE}/media/${encodeURIComponent(mediaId)}/playback`,
    {
      method: 'POST',
    }
  );
}

export async function clearMediaPlayback(mediaId: string): Promise<void> {
  await apiRequest<void>(
    `${LISTENING_CONTENT_BASE}/media/${encodeURIComponent(mediaId)}/playback`,
    {
      method: 'DELETE',
    }
  );
}

// ============================================================================
// Content Service: Lessons & Transcript (/ms/v1/contents/listening)
// ============================================================================

export async function createLesson(input: CreateLessonRequest): Promise<LessonDetail> {
  return apiRequest<LessonDetail>(`${LISTENING_CONTENT_BASE}/lessons`, {
    method: 'POST',
    body: JSON.stringify(input),
  });
}

export interface ListMyLessonsParams {
  scope?: LessonScope;
  status?: LessonStatus;
  page?: number;
}

export interface ListCatalogParams {
  topic?: LessonTopic;
  level?: LessonLevel;
  source?: LessonSourceType;
  q?: string;
  page?: number;
}

export async function listCatalog(params: ListCatalogParams = {}): Promise<PageResult<CatalogEntry>> {
  const query = new URLSearchParams();
  if (params.topic) query.set('topic', params.topic);
  if (params.level) query.set('level', params.level);
  if (params.source) query.set('source', params.source);
  if (params.q) query.set('q', params.q);
  if (params.page !== undefined) query.set('page', String(params.page));

  // The shared client works without a token and returns 401 as an ApiError.
  const search = query.toString();
  return apiRequest<PageResult<CatalogEntry>>(
    `${LISTENING_CONTENT_BASE}/lessons${search ? `?${search}` : ''}`
  );
}

export async function listMyCatalogLessons(
  params: Pick<ListMyLessonsParams, 'status' | 'page'> = {}
): Promise<PageResult<CatalogLessonDetail>> {
  const query = new URLSearchParams({ scope: 'CATALOG' });
  if (params.status) query.set('status', params.status);
  if (params.page !== undefined) query.set('page', String(params.page));
  return apiRequest<PageResult<CatalogLessonDetail>>(
    `${LISTENING_CONTENT_BASE}/lessons/mine?${query}`
  );
}

function transitionCatalogLesson(
  id: string,
  version: number,
  action: 'publish' | 'archive' | 'restore'
): Promise<CatalogLessonDetail> {
  return apiRequest<CatalogLessonDetail>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(id)}/${action}`,
    { method: 'POST', body: JSON.stringify({ version }) }
  );
}

export function publishLesson(id: string, version: number): Promise<CatalogLessonDetail> {
  return transitionCatalogLesson(id, version, 'publish');
}

export function archiveLesson(id: string, version: number): Promise<CatalogLessonDetail> {
  return transitionCatalogLesson(id, version, 'archive');
}

export function restoreLesson(id: string, version: number): Promise<CatalogLessonDetail> {
  return transitionCatalogLesson(id, version, 'restore');
}

export async function listMyLessons(
  params: ListMyLessonsParams = {}
): Promise<PageResult<LessonDetail>> {
  const query = new URLSearchParams();
  if (params.scope) {
    query.set('scope', params.scope);
  }
  if (params.status) {
    query.set('status', params.status);
  }
  if (params.page !== undefined) {
    query.set('page', String(params.page));
  }
  const qs = query.toString();
  return apiRequest<PageResult<LessonDetail>>(
    `${LISTENING_CONTENT_BASE}/lessons/mine${qs ? `?${qs}` : ''}`
  );
}

export async function getLesson(lessonId: string): Promise<LessonDetail> {
  return apiRequest<LessonDetail>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}`
  );
}

export async function updateLesson(
  lessonId: string,
  input: UpdateLessonRequest
): Promise<LessonDetail> {
  return apiRequest<LessonDetail>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}`,
    {
      method: 'PUT',
      body: JSON.stringify(input),
    }
  );
}

export async function deleteLesson(lessonId: string): Promise<void> {
  await apiRequest<void>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}`,
    {
      method: 'DELETE',
    }
  );
}

export async function getTranscript(lessonId: string): Promise<LessonTranscript> {
  return apiRequest<LessonTranscript>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/transcript`
  );
}

export async function putTranscript(
  lessonId: string,
  input: PutTranscriptRequest
): Promise<LessonTranscript> {
  return apiRequest<LessonTranscript>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/transcript`,
    {
      method: 'PUT',
      body: JSON.stringify(input),
    }
  );
}

export async function startLessonPlayback(lessonId: string): Promise<PlaybackResponse> {
  return apiRequest<PlaybackResponse>(
    `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/playback`,
    {
      method: 'POST',
    }
  );
}

export async function getLessonSummaries(ids: string[]): Promise<LessonSummary[]> {
  if (ids.length === 0) {
    return [];
  }
  if (ids.length > MAX_LESSON_SUMMARIES_IDS) {
    throw new ApiError(400, 'Chỉ có thể truy vấn tối đa 50 bài nghe mỗi lần.', {
      code: 'VALIDATION_FAILED',
      message: 'ids exceeds limit of 50',
      details: { field: 'ids', max: MAX_LESSON_SUMMARIES_IDS },
    });
  }
  const encodedIds = ids.map((id) => encodeURIComponent(id)).join(',');
  return apiRequest<LessonSummary[]>(
    `${LISTENING_CONTENT_BASE}/lessons/summaries?ids=${encodedIds}`
  );
}

// ============================================================================
// Interaction Service: Progress & Notes (/api/v1/interactions/listening)
// ============================================================================

export async function putProgress(
  lessonId: string,
  input: PutListeningProgressRequest
): Promise<ListeningProgress> {
  return apiRequest<ListeningProgress>(
    `${LISTENING_INTERACTION_BASE}/progress/${encodeURIComponent(lessonId)}`,
    {
      method: 'PUT',
      body: JSON.stringify(input),
    }
  );
}

export async function getProgress(lessonId: string): Promise<ListeningProgress> {
  return apiRequest<ListeningProgress>(
    `${LISTENING_INTERACTION_BASE}/progress/${encodeURIComponent(lessonId)}`
  );
}

export async function listMyProgress(page: number = 0): Promise<PageResult<ListeningProgress>> {
  const params = new URLSearchParams({ page: String(page) });
  return apiRequest<PageResult<ListeningProgress>>(
    `${LISTENING_INTERACTION_BASE}/progress/me?${params.toString()}`
  );
}

export async function listNotes(lessonId: string): Promise<ListeningNote[]> {
  return apiRequest<ListeningNote[]>(
    `${LISTENING_INTERACTION_BASE}/lessons/${encodeURIComponent(lessonId)}/notes`
  );
}

export async function createNote(
  lessonId: string,
  input: CreateListeningNoteRequest
): Promise<ListeningNote> {
  return apiRequest<ListeningNote>(
    `${LISTENING_INTERACTION_BASE}/lessons/${encodeURIComponent(lessonId)}/notes`,
    {
      method: 'POST',
      body: JSON.stringify(input),
    }
  );
}

export async function updateNote(
  noteId: string,
  input: UpdateListeningNoteRequest
): Promise<ListeningNote> {
  return apiRequest<ListeningNote>(
    `${LISTENING_INTERACTION_BASE}/notes/${encodeURIComponent(noteId)}`,
    {
      method: 'PUT',
      body: JSON.stringify(input),
    }
  );
}

export async function deleteNote(noteId: string): Promise<void> {
  await apiRequest<void>(
    `${LISTENING_INTERACTION_BASE}/notes/${encodeURIComponent(noteId)}`,
    {
      method: 'DELETE',
    }
  );
}

// ============================================================================
// Admin Moderation & Quota (/ms/v1/contents/listening/admin)
// ============================================================================

export async function adminListLessons(
  params: AdminListLessonsParams = {}
): Promise<AdminLessonPage> {
  const query = new URLSearchParams();
  if (params.scope) {
    query.set('scope', params.scope);
  }
  if (params.status) {
    query.set('status', params.status);
  }
  if (params.ownerId) {
    query.set('ownerId', params.ownerId);
  }
  if (params.q && params.q.trim().length > 0) {
    query.set('q', params.q.trim());
  }
  if (params.page !== undefined) {
    query.set('page', String(params.page));
  }
  const qs = query.toString();
  const suffix = qs ? `?${qs}` : '';
  return apiRequest<AdminLessonPage>(`${LISTENING_CONTENT_BASE}/admin/lessons${suffix}`);
}

export async function adminTakedownLesson(
  id: string,
  input: AdminTakedownRequest
): Promise<AdminLessonItem> {
  return apiRequest<AdminLessonItem>(
    `${LISTENING_CONTENT_BASE}/admin/lessons/${encodeURIComponent(id)}/takedown`,
    {
      method: 'POST',
      body: JSON.stringify(input),
    }
  );
}

export async function adminRestoreLesson(
  id: string,
  version: number
): Promise<AdminLessonItem> {
  return apiRequest<AdminLessonItem>(
    `${LISTENING_CONTENT_BASE}/admin/lessons/${encodeURIComponent(id)}/restore`,
    {
      method: 'POST',
      body: JSON.stringify({ version }),
    }
  );
}

export async function adminGetUserUsage(userId: string): Promise<UserUsageResponse> {
  return apiRequest<UserUsageResponse>(
    `${LISTENING_CONTENT_BASE}/admin/users/${encodeURIComponent(userId)}/usage`
  );
}

export async function adminUpdateUserQuota(
  userId: string,
  body: UpdateUserQuotaRequest
): Promise<UserUsageResponse> {
  return apiRequest<UserUsageResponse>(
    `${LISTENING_CONTENT_BASE}/admin/users/${encodeURIComponent(userId)}/quota`,
    {
      method: 'PUT',
      body: JSON.stringify(body),
    }
  );
}

export async function adminGetStorage(): Promise<AdminStorageResponse> {
  return apiRequest<AdminStorageResponse>(`${LISTENING_CONTENT_BASE}/admin/storage`);
}
