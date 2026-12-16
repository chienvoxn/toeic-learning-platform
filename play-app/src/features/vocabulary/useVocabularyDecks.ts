import { useQuery } from '@tanstack/react-query';
import { ApiClientError, DeckSummaryView, fetchDecks } from '@/api';

export const VOCABULARY_DECKS_KEY = ['vocabulary', 'decks'] as const;

export function shouldRetryVocabularyError(
  failureCount: number,
  error: unknown
): boolean {
  if (error instanceof ApiClientError && error.status === 503) {
    return failureCount < 2;
  }
  return false;
}

export function useVocabularyDecks(category?: string) {
  return useQuery<DeckSummaryView[]>({
    queryKey: [...VOCABULARY_DECKS_KEY, category ?? 'all'],
    queryFn: () => fetchDecks(category),
    retry: shouldRetryVocabularyError,
  });
}
