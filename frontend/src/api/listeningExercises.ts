import {
  extractListeningErrorPayload,
  LISTENING_CONTENT_BASE,
  LISTENING_INTERACTION_BASE,
} from '@/api/listening';
import { apiRequest, getAuthToken } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import type {
  ExerciseAttemptDetail,
  ExerciseAttemptSummary,
  ExerciseHistoryPage,
  ExerciseInProgressAttempt,
  ExerciseSet,
  ExerciseStartResult,
  ExerciseStatistics,
  ExerciseSubmitRequest,
  PutExercisesRequest,
} from '@/types/listeningExercises';

function exercisesPath(lessonId: string) {
  return `${LISTENING_CONTENT_BASE}/lessons/${encodeURIComponent(lessonId)}/exercises`;
}

export function getExercises(lessonId: string): Promise<ExerciseSet> {
  return apiRequest<ExerciseSet>(exercisesPath(lessonId), { cache: 'no-store' });
}

export function putExercises(lessonId: string, input: PutExercisesRequest): Promise<ExerciseSet> {
  return apiRequest<ExerciseSet>(exercisesPath(lessonId), {
    method: 'PUT',
    body: JSON.stringify(input),
  });
}

export function extractExerciseError(error: unknown) {
  const payload = extractListeningErrorPayload(error);
  const field = payload?.details?.field;
  return {
    code: payload?.code,
    status: payload?.status,
    field: typeof field === 'string' ? field : undefined,
  };
}

const INTERACTION_EXERCISES_BASE = `${LISTENING_INTERACTION_BASE}/exercises`;

function publicAttempt(attempt: ExerciseInProgressAttempt): ExerciseInProgressAttempt {
  return {
    attemptId: attempt.attemptId,
    status: attempt.status,
    expiresAt: attempt.expiresAt,
    totalQuestions: attempt.totalQuestions,
    questions: attempt.questions.map(({ position, prompt, options, startMs, endMs }) => ({
      position,
      prompt,
      options: { A: options.A, B: options.B, C: options.C, ...(options.D ? { D: options.D } : {}) },
      startMs,
      endMs,
    })),
  };
}

function parseRetryAfterSeconds(raw: string | null): number | undefined {
  if (!raw) return undefined;
  const trimmed = raw.trim();
  if (/^\d+$/.test(trimmed)) {
    const seconds = Number(trimmed);
    return Number.isFinite(seconds) && seconds >= 0 ? seconds : undefined;
  }
  const parsedDate = Date.parse(trimmed);
  if (!Number.isNaN(parsedDate)) {
    const diffSeconds = Math.max(0, Math.ceil((parsedDate - Date.now()) / 1000));
    return diffSeconds;
  }
  return undefined;
}

export async function startExerciseAttempt(lessonId: string): Promise<ExerciseStartResult> {
  const headers = new Headers({ 'Content-Type': 'application/json' });
  const token = getAuthToken();
  if (token) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  const response = await fetch(
    `${INTERACTION_EXERCISES_BASE}/lessons/${encodeURIComponent(lessonId)}/attempts`,
    {
      method: 'POST',
      headers,
      cache: 'no-store',
    },
  );
  if (!response.ok) {
    let errorData: unknown = null;
    let message = `Lỗi yêu cầu (${response.status}): ${response.statusText}`;
    try {
      const contentType = response.headers.get('content-type');
      if (contentType && contentType.includes('application/json')) {
        errorData = await response.json();
        if (typeof errorData === 'object' && errorData !== null && 'message' in errorData) {
          message = String((errorData as { message: unknown }).message);
        }
      } else {
        const text = await response.text();
        if (text) message = text;
      }
    } catch {
      // Fallback to HTTP status text
    }
    const retryAfterSeconds = parseRetryAfterSeconds(response.headers.get('Retry-After'));
    if (retryAfterSeconds !== undefined && typeof errorData === 'object' && errorData !== null) {
      (errorData as Record<string, unknown>).retryAfterSeconds = retryAfterSeconds;
    } else if (retryAfterSeconds !== undefined) {
      errorData = { retryAfterSeconds };
    }
    throw new ApiError(response.status, message, errorData);
  }
  const attempt = (await response.json()) as ExerciseInProgressAttempt;
  return { attempt: publicAttempt(attempt), created: response.status === 201 };
}

export async function getExerciseAttempt(attemptId: string, signal?: AbortSignal): Promise<ExerciseAttemptDetail> {
  const attempt = await apiRequest<ExerciseAttemptDetail>(
    `${INTERACTION_EXERCISES_BASE}/attempts/${encodeURIComponent(attemptId)}`,
    { cache: 'no-store', signal },
  );
  return attempt.status === 'IN_PROGRESS' ? publicAttempt(attempt) : attempt;
}

export async function submitExerciseAttempt(
  attemptId: string,
  input: ExerciseSubmitRequest,
): Promise<ExerciseAttemptSummary> {
  const { attemptId: id, status, correctCount, totalQuestions, scorePercent, submittedAt } =
    await apiRequest<ExerciseAttemptSummary>(
      `${INTERACTION_EXERCISES_BASE}/attempts/${encodeURIComponent(attemptId)}/submit`,
      {
        method: 'POST',
        cache: 'no-store',
        body: JSON.stringify(input),
      },
    );
  return { attemptId: id, status, correctCount, totalQuestions, scorePercent, submittedAt };
}

export function getExerciseHistory(params?: {
  lessonId?: string;
  page?: number;
}): Promise<ExerciseHistoryPage> {
  const search = new URLSearchParams();
  if (params?.lessonId) search.set('lessonId', params.lessonId);
  if (params?.page !== undefined) search.set('page', String(params.page));
  const qs = search.toString();
  return apiRequest<ExerciseHistoryPage>(
    `${INTERACTION_EXERCISES_BASE}/attempts${qs ? `?${qs}` : ''}`,
    { cache: 'no-store' },
  );
}

export function getExerciseStats(): Promise<ExerciseStatistics> {
  return apiRequest<ExerciseStatistics>(`${INTERACTION_EXERCISES_BASE}/stats/me`, {
    cache: 'no-store',
  });
}

export function extractExerciseAttemptError(error: unknown) {
  const payload = extractListeningErrorPayload(error);
  const rawData =
    error instanceof ApiError && typeof error.details === 'object' && error.details !== null
      ? (error.details as Record<string, unknown>)
      : null;
  const retryAfterSeconds =
    typeof rawData?.retryAfterSeconds === 'number' ? rawData.retryAfterSeconds : undefined;
  return {
    status: payload?.status,
    code: payload?.code,
    message: payload?.message,
    retryAfterSeconds,
  };
}
