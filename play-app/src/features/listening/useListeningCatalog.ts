import { useQuery } from '@tanstack/react-query';
import {
  ApiClientError,
  listListeningCatalog,
  mapListeningError,
  type LessonSourceType,
} from '@/api';

export interface UseListeningCatalogOptions {
  q?: string;
  source?: LessonSourceType;
}

export function useListeningCatalog(options: UseListeningCatalogOptions = {}) {
  const query = useQuery({
    queryKey: ['listening-catalog', options.q ?? '', options.source ?? 'ALL'],
    queryFn: () =>
      listListeningCatalog({
        q: options.q,
        source: options.source,
      }),
    retry: (failureCount, error) => {
      if (error instanceof ApiClientError && error.status === 503) {
        return failureCount < 2;
      }
      return false;
    },
  });

  return {
    lessons: query.data?.items ?? [],
    isLoading: query.isLoading,
    errorMessage: query.error ? mapListeningError(query.error) : null,
    refetch: query.refetch,
  };
}
