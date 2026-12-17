import { useCallback, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { lookupWord, saveVocabularyCard } from '@/api/vocabularyApi';
import { ApiClientError, LookupCardView } from '@/api/types';

export type LookupQueryResult =
  | { kind: 'found'; card: LookupCardView }
  | { kind: 'not_found'; word: string };

const LOOKUP_STALE_TIME_MS = 5 * 60 * 1000;

function mapLookupErrorMessage(error: unknown): {
  message: string;
  canRetry: boolean;
} {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return {
        message: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.',
        canRetry: false,
      };
    }
    if (error.status === 403) {
      return {
        message: 'Tài khoản của bạn không thể lưu từ',
        canRetry: false,
      };
    }
    if (error.status === 429) {
      return {
        message: 'Bạn tra từ hơi nhanh, thử lại sau vài giây',
        canRetry: true,
      };
    }
    if (error.status === 503 || error.status === 0 || error.status >= 500) {
      return {
        message: 'Kết nối tạm thời gián đoạn. Vui lòng thử lại.',
        canRetry: true,
      };
    }
  }
  return {
    message: 'Không thể tra từ lúc này. Vui lòng thử lại.',
    canRetry: true,
  };
}

function mapSaveErrorMessage(error: unknown): string {
  if (error instanceof ApiClientError) {
    if (error.status === 409 || error.code === 'QUOTA_EXCEEDED') {
      return 'Bạn đã lưu tối đa 1.000 từ';
    }
    if (error.status === 403) {
      return 'Tài khoản của bạn không thể lưu từ';
    }
    if (error.status === 429) {
      return 'Bạn thao tác hơi nhanh, thử lại sau vài giây';
    }
    if (error.status === 401) {
      return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
    }
  }
  return 'Không thể lưu từ lúc này. Vui lòng thử lại.';
}

export function useWordLookup() {
  const queryClient = useQueryClient();
  const [selectedWord, setSelectedWord] = useState<string | null>(null);
  const [isSaving, setIsSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);
  const savingRef = useRef(false);

  const normalizedKey = selectedWord ? selectedWord.trim().toLowerCase() : '';

  const query = useQuery<LookupQueryResult>({
    queryKey: ['vocabulary', 'lookup', normalizedKey],
    enabled: normalizedKey.length > 0,
    staleTime: LOOKUP_STALE_TIME_MS,
    gcTime: LOOKUP_STALE_TIME_MS,
    retry: (failureCount, error) => {
      if (failureCount >= 2) return false;
      if (error instanceof ApiClientError) {
        return error.status === 0 || error.status === 503 || error.status >= 500;
      }
      return true;
    },
    queryFn: async () => {
      const targetWord = selectedWord?.trim() ?? '';
      try {
        const card = await lookupWord(targetWord);
        return { kind: 'found', card };
      } catch (err) {
        if (
          err instanceof ApiClientError &&
          (err.status === 404 || err.code === 'WORD_NOT_FOUND')
        ) {
          return { kind: 'not_found', word: targetWord };
        }
        throw err;
      }
    },
  });

  const openLookup = useCallback((word: string) => {
    const trimmed = word.trim();
    if (!trimmed) return;
    setSaveError(null);
    setSelectedWord(trimmed);
  }, []);

  const closeLookup = useCallback(() => {
    setSelectedWord(null);
    setSaveError(null);
  }, []);

  const card = query.data?.kind === 'found' ? query.data.card : null;
  const isNotFound = query.data?.kind === 'not_found';

  const saveCard = useCallback(async () => {
    if (!card || card.saved || savingRef.current) {
      return;
    }
    savingRef.current = true;
    setIsSaving(true);
    setSaveError(null);

    try {
      const response = await saveVocabularyCard({ cardId: card.cardId });
      queryClient.setQueryData<LookupQueryResult>(
        ['vocabulary', 'lookup', normalizedKey],
        (prev: LookupQueryResult | undefined) => {
          if (!prev || prev.kind !== 'found') return prev;
          return {
            kind: 'found',
            card: {
              ...prev.card,
              saved: response.saved ?? true,
            },
          };
        }
      );
      await queryClient.invalidateQueries({ queryKey: ['vocabulary', 'decks'] });
    } catch (err) {
      setSaveError(mapSaveErrorMessage(err));
    } finally {
      savingRef.current = false;
      setIsSaving(false);
    }
  }, [card, normalizedKey, queryClient]);

  const mappedError = query.error ? mapLookupErrorMessage(query.error) : null;

  return {
    selectedWord,
    isOpen: selectedWord !== null,
    isLoading: query.isLoading || query.isFetching,
    card,
    isNotFound,
    errorMessage: mappedError?.message ?? null,
    canRetry: mappedError?.canRetry ?? false,
    retry: query.refetch,
    isSaving,
    saveError,
    openLookup,
    closeLookup,
    saveCard,
  };
}
