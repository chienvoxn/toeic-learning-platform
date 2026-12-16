import { useQuery } from '@tanstack/react-query';
import { ApiClientError, fetchGameMe, GameMeResponse } from '@/api';

export const GAME_ME_QUERY_KEY = ['game', 'me'] as const;

export function isGameUnavailableError(error: unknown): boolean {
  if (error instanceof ApiClientError) {
    return (
      error.status === 404 ||
      error.status === 501 ||
      error.status === 0 ||
      error.status === 503
    );
  }
  return false;
}

export function useGameMe(enabled = true) {
  return useQuery<GameMeResponse>({
    queryKey: GAME_ME_QUERY_KEY,
    queryFn: fetchGameMe,
    enabled,
    retry: (failureCount, error) => {
      if (error instanceof ApiClientError && (error.status === 404 || error.status === 501 || error.status === 401)) {
        return false;
      }
      return failureCount < 1;
    },
  });
}
