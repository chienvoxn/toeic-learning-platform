import { apiRequest } from './client';
import {
  DeckDetailView,
  DeckSummaryView,
  LookupCardView,
  SaveCardRequest,
  SavedCardView,
  StudyQueueView,
  SubmitReviewRequest,
  SubmitReviewResponse,
} from './types';

export function fetchDecks(category?: string): Promise<DeckSummaryView[]> {
  const query = category ? `?category=${encodeURIComponent(category)}` : '';
  return apiRequest<DeckSummaryView[]>(`/ms/v1/vocabulary/decks${query}`);
}

export function fetchDeckDetail(deckId: string): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}`
  );
}

export function fetchStudyQueue(
  deckId?: string,
  limit = 20
): Promise<StudyQueueView> {
  const params = new URLSearchParams();
  if (deckId) {
    params.set('deckId', deckId);
  }
  params.set('limit', String(limit));
  return apiRequest<StudyQueueView>(
    `/ms/v1/vocabulary/reviews/queue?${params.toString()}`
  );
}

export function submitReview(
  request: SubmitReviewRequest
): Promise<SubmitReviewResponse> {
  return apiRequest<SubmitReviewResponse>('/ms/v1/vocabulary/reviews', {
    method: 'POST',
    body: JSON.stringify(request),
  });
}

export function lookupWord(word: string): Promise<LookupCardView> {
  const cleaned = word.trim();
  return apiRequest<LookupCardView>(
    `/ms/v1/vocabulary/lookup?word=${encodeURIComponent(cleaned)}`
  );
}

export function saveVocabularyCard(
  request: SaveCardRequest
): Promise<SavedCardView> {
  return apiRequest<SavedCardView>('/ms/v1/vocabulary/saved-cards', {
    method: 'POST',
    body: JSON.stringify(request),
  });
}
