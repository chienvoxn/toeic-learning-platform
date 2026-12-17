import { apiRequest, apiResponse } from '@/lib/api-client';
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
  AdminModerationScope,
  AdminDeckPageView,
  AdminDeckSummaryView,
  AdminRemoveDeckRequest,
  AdminRestoreDeckRequest,
  DeckAuditEntryView,
  AdminUserUsageView,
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
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}${query}`,
    // The metadata ETag can stay unchanged when the cards change.
    { cache: 'no-store' },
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

export async function downloadVocabularyCsv(deckId: string): Promise<void> {
  const response = await apiResponse(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/export.csv`,
    { cache: 'no-store' },
  );
  const filename = response.headers.get('Content-Disposition')?.match(/filename="([^"]+)"/i)?.[1];
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = filename ?? 'vocabulary.csv';
  document.body.append(link);
  try {
    link.click();
  } finally {
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}

export function importVocabularyCsv(deckId: string, version: number, file: File) {
  const body = new FormData();
  body.append('file', file);
  body.append('mode', 'APPEND');
  return apiRequest<{ created: number; skipped: number }>(
    `/ms/v1/vocabulary/decks/${encodeURIComponent(deckId)}/import`,
    { method: 'POST', headers: { 'If-Match': String(version) }, body },
  );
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

export interface AdminDeckListParams {
  scope?: AdminModerationScope;
  status?: string;
  q?: string;
  page?: number;
  size?: number;
}

export async function getAdminVocabularyDecks(
  params: AdminDeckListParams = {}
): Promise<AdminDeckPageView> {
  const searchParams = new URLSearchParams();
  if (params.scope) searchParams.set('scope', params.scope);
  if (params.status) searchParams.set('status', params.status);
  if (params.q && params.q.trim()) searchParams.set('q', params.q.trim());
  if (params.page !== undefined) searchParams.set('page', String(params.page));
  if (params.size !== undefined) searchParams.set('size', String(params.size));
  const query = searchParams.toString();
  return apiRequest<AdminDeckPageView>(
    `/ms/v1/vocabulary/admin/decks${query ? `?${query}` : ''}`
  );
}

export async function getAdminVocabularyDeckDetail(
  deckId: string
): Promise<DeckDetailView> {
  return apiRequest<DeckDetailView>(
    `/ms/v1/vocabulary/admin/decks/${encodeURIComponent(deckId)}`
  );
}

export async function removeAdminVocabularyDeck(
  deckId: string,
  version: number,
  payload: AdminRemoveDeckRequest
): Promise<AdminDeckSummaryView> {
  return apiRequest<AdminDeckSummaryView>(
    `/ms/v1/vocabulary/admin/decks/${encodeURIComponent(deckId)}/remove`,
    {
      method: 'POST',
      headers: { 'If-Match': String(version) },
      body: JSON.stringify(payload),
    }
  );
}

export async function restoreAdminVocabularyDeck(
  deckId: string,
  version: number,
  payload: AdminRestoreDeckRequest
): Promise<AdminDeckSummaryView> {
  return apiRequest<AdminDeckSummaryView>(
    `/ms/v1/vocabulary/admin/decks/${encodeURIComponent(deckId)}/restore`,
    {
      method: 'POST',
      headers: { 'If-Match': String(version) },
      body: JSON.stringify(payload),
    }
  );
}

export async function getAdminVocabularyDeckAudit(
  deckId: string
): Promise<DeckAuditEntryView[]> {
  return apiRequest<DeckAuditEntryView[]>(
    `/ms/v1/vocabulary/admin/decks/${encodeURIComponent(deckId)}/audit`
  );
}

export async function getAdminVocabularyUserUsage(
  userId: string
): Promise<AdminUserUsageView> {
  return apiRequest<AdminUserUsageView>(
    `/ms/v1/vocabulary/admin/usage?userId=${encodeURIComponent(userId)}`
  );
}
