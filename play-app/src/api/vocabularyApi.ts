import { apiRequest } from './client';
import {
  CardInputRequest,
  CopyDeckRequest,
  DeckDetailView,
  DeckMetadataRequest,
  DeckStatus,
  DeckSummaryView,
  FlashcardDetailView,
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

export function fetchMyDecks(status?: DeckStatus): Promise<DeckSummaryView[]> {
  const query = status ? `?status=${encodeURIComponent(status)}` : '';
  return apiRequest<DeckSummaryView[]>(`/ms/v1/vocabulary/decks/mine${query}`);
}

export function fetchDeckDetail(
  deckId: string,
  includeDeleted = false
): Promise<DeckDetailView> {
  const query = includeDeleted ? '?includeDeleted=true' : '';
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}${query}`,
    // The metadata ETag can stay unchanged when the cards change.
    { cache: 'no-store' },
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

export function reorderCards(deckId: string, orderedCardIds: string[]) {
  return apiRequest<FlashcardDetailView[]>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/order`,
    { method: 'PUT', body: JSON.stringify({ orderedCardIds }) },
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

export function createDeck(
  payload: DeckMetadataRequest
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>('/ms/v1/vocabulary/decks', {
    method: 'POST',
    body: JSON.stringify(payload),
  });
}

export function updateDeck(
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

export function transitionDeck(
  deckId: string,
  version: number,
  action: 'archive' | 'unarchive' | 'restore'
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/${action}`,
    {
      method: 'POST',
      headers: { 'If-Match': String(version) },
    }
  );
}

export function deleteDeck(deckId: string, version: number): Promise<void> {
  return apiRequest<void>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}`,
    {
      method: 'DELETE',
      headers: { 'If-Match': String(version) },
    }
  );
}

export function copyDeck(
  deckId: string,
  payload?: CopyDeckRequest
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/copy`,
    {
      method: 'POST',
      body: payload ? JSON.stringify(payload) : undefined,
    }
  );
}

export function createCard(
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

export function updateCard(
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

export function deleteCard(deckId: string, cardId: string): Promise<void> {
  return apiRequest<void>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/cards/${encodeURIComponent(cardId)}`,
    {
      method: 'DELETE',
    }
  );
}

export function restoreCard(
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
