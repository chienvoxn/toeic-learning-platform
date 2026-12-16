import { useQuery } from '@tanstack/react-query';
import { DeckDetailView, fetchDeckDetail } from '@/api';
import { shouldRetryVocabularyError } from './useVocabularyDecks';

export function useDeckDetail(deckId: string) {
  return useQuery<DeckDetailView>({
    queryKey: ['vocabulary', 'deck', deckId],
    queryFn: () => fetchDeckDetail(deckId),
    enabled: Boolean(deckId),
    retry: shouldRetryVocabularyError,
  });
}
