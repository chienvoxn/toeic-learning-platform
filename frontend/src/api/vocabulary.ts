import { apiRequest } from '@/lib/api-client';
import {
  DeckSummaryView,
  DeckDetailView,
  FlashcardDetailView,
  StudyQueueView,
  SubmitReviewRequest,
  SubmitReviewResponse,
  LearnerVocabularyProgressView,
  ReviewHistoryPageView,
  DeckStatus,
  DeckMetadataRequest,
  PublishDeckRequest,
  CardInputRequest,
  ReorderCardsRequest,
} from '@/types/vocabulary';

export async function getVocabularyDecks(): Promise<DeckSummaryView[]> {
  return apiRequest<DeckSummaryView[]>('/ms/v1/vocabulary/decks');
}

export async function getVocabularyDeckDetail(
  deckId: string,
  includeDeleted: boolean = false
): Promise<DeckDetailView> {
  const query = includeDeleted ? '?includeDeleted=true' : '';
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}${query}`
  );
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

export async function getMyVocabularyDecks(status?: DeckStatus): Promise<DeckSummaryView[]> {
  const query = status ? `?status=${encodeURIComponent(status)}` : '';
  return apiRequest<DeckSummaryView[]>(`/ms/v1/vocabulary/decks/mine${query}`);
}

export async function createVocabularyDeck(
  payload: DeckMetadataRequest
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>('/ms/v1/vocabulary/decks', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export async function updateVocabularyDeck(
  deckId: string,
  version: number,
  payload: Partial<DeckMetadataRequest>
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}`,
    {
      method: 'PATCH',
      headers: { 'If-Match': String(version) },
      body: JSON.stringify(payload),
    }
  );
}

export async function publishVocabularyDeck(
  deckId: string,
  version: number,
  payload: PublishDeckRequest
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/publish`,
    {
      method: 'POST',
      headers: { 'If-Match': String(version) },
      body: JSON.stringify(payload),
    }
  );
}

export async function transitionVocabularyDeck(
  deckId: string,
  version: number,
  action: 'unpublish' | 'archive' | 'unarchive' | 'restore'
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/${action}`,
    {
      method: 'POST',
      headers: { 'If-Match': String(version) },
    }
  );
}

export async function deleteVocabularyDeck(
  deckId: string,
  version: number
): Promise<void> {
  await apiRequest<void>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}`,
    {
      method: 'DELETE',
      headers: { 'If-Match': String(version) },
    }
  );
}

export async function createVocabularyCard(
  deckId: string,
  payload: CardInputRequest
): Promise<FlashcardDetailView> {
  return apiRequest<FlashcardDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    }
  );
}

export async function updateVocabularyCard(
  deckId: string,
  cardId: string,
  contentVersion: number,
  payload: CardInputRequest
): Promise<FlashcardDetailView> {
  return apiRequest<FlashcardDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/${encodeURIComponent(cardId)}`,
    {
      method: 'PATCH',
      headers: { 'If-Match': String(contentVersion) },
      body: JSON.stringify(payload),
    }
  );
}

export async function deleteVocabularyCard(
  deckId: string,
  cardId: string
): Promise<void> {
  await apiRequest<void>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/${encodeURIComponent(cardId)}`,
    {
      method: 'DELETE',
    }
  );
}

export async function restoreVocabularyCard(
  deckId: string,
  cardId: string
): Promise<FlashcardDetailView> {
  return apiRequest<FlashcardDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/${encodeURIComponent(cardId)}/restore`,
    {
      method: 'POST',
    }
  );
}

export async function reorderVocabularyCards(
  deckId: string,
  payload: ReorderCardsRequest
): Promise<FlashcardDetailView[]> {
  return apiRequest<FlashcardDetailView[]>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/order`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    }
  );
}
