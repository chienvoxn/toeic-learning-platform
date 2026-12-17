import { useQuery } from '@tanstack/react-query';
import { DeckDetailView, fetchDeckDetail } from '@/api';
import { shouldRetryVocabularyError } from './useVocabularyDecks';

export function useDeckDetail(deckId: string, includeDeleted = false) {
  return useQuery<DeckDetailView>({
    queryKey: ['vocabulary', 'deck', deckId, includeDeleted],
    queryFn: () => fetchDeckDetail(deckId, includeDeleted),
    enabled: Boolean(deckId),
    retry: shouldRetryVocabularyError,
  });
}
