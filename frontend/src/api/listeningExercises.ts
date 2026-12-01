import { extractListeningErrorPayload, LISTENING_CONTENT_BASE } from '@/api/listening';
import { apiRequest } from '@/lib/api-client';
import type { ExerciseSet, PutExercisesRequest } from '@/types/listeningExercises';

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
