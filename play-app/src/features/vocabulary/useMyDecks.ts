import { useQuery } from '@tanstack/react-query';
import { fetchMyDecks } from '@/api/vocabularyApi';
import { DeckStatus } from '@/api/types';

export function useMyDecks(status: DeckStatus = 'ACTIVE', enabled = true) {
  return useQuery({
    queryKey: ['vocabulary', 'my-decks', status],
    queryFn: () => fetchMyDecks(status),
    enabled,
  });
}
