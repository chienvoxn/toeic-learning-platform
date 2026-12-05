import { apiRequest } from '@/lib/api-client';
import type { OwnedQuiz, ProvenanceReviewResponse } from '@/types/quiz';

export function reviewQuizProvenance(quizId: string): Promise<ProvenanceReviewResponse> {
  return apiRequest<ProvenanceReviewResponse>(
    `/ms/v1/contents/quizzes/${encodeURIComponent(quizId)}/provenance/review`,
    {
      method: 'POST',
      body: JSON.stringify({ acknowledged: true }),
      cache: 'no-store',
    },
  );
}

export function listMyQuizzes(signal?: AbortSignal): Promise<OwnedQuiz[]> {
  return apiRequest<OwnedQuiz[]>('/ms/v1/contents/quizzes/mine', {
    signal,
    cache: 'no-store',
  });
}
