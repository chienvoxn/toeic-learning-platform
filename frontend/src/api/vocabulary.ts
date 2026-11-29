import { apiRequest } from '@/lib/api-client';
import {
  DeckSummaryView,
  DeckDetailView,
  StudyQueueView,
  SubmitReviewRequest,
  SubmitReviewResponse,
  LearnerVocabularyProgressView,
  ReviewHistoryPageView,
} from '@/types/vocabulary';

export async function getVocabularyDecks(): Promise<DeckSummaryView[]> {
  return apiRequest<DeckSummaryView[]>('/ms/v1/vocabulary/decks');
}

export async function getVocabularyDeckDetail(deckId: string): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(`/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}`);
}

export async function getStudyQueue(deckId?: string | null, limit: number = 20): Promise<StudyQueueView> {
  const params = new URLSearchParams();
  if (deckId) {
    params.set('deckId', deckId);
  }
  if (limit) {
    params.set('limit', String(limit));
  }
  const queryString = params.toString();
  const endpoint = `/ms/v1/vocabulary/reviews/queue${queryString ? `?${queryString}` : ''}`;
  return apiRequest<StudyQueueView>(endpoint);
}

export async function submitReview(request: SubmitReviewRequest): Promise<SubmitReviewResponse> {
  return apiRequest<SubmitReviewResponse>('/ms/v1/vocabulary/reviews', {
    method: 'POST',
    body: JSON.stringify(request),
  });
}

export async function getLearnerVocabularyProgress(): Promise<LearnerVocabularyProgressView> {
  return apiRequest<LearnerVocabularyProgressView>('/ms/v1/vocabulary/progress/me');
}

export async function getReviewHistory(page: number = 0, size: number = 20): Promise<ReviewHistoryPageView> {
  return apiRequest<ReviewHistoryPageView>(`/ms/v1/vocabulary/reviews/history?page=${page}&size=${size}`);
}
