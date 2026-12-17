import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  copyDeck,
  createCard,
  createDeck,
  deleteCard,
  deleteDeck,
  reorderCards,
  restoreCard,
  transitionDeck,
  updateCard,
  updateDeck,
} from '@/api/vocabularyApi';
import {
  ApiClientError,
  CardInputRequest,
  CopyDeckRequest,
  DeckMetadataRequest,
} from '@/api/types';

function isStaleVersionError(error: unknown): boolean {
  return error instanceof ApiClientError && error.code === 'STALE_VERSION';
}

export function useCreateDeck() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (payload: DeckMetadataRequest) => createDeck(payload),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
    },
  });
}

export function useUpdateDeck(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      version,
      payload,
    }: {
      version: number;
      payload: Partial<DeckMetadataRequest>;
    }) => updateDeck(deckId, version, payload),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] });
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
    },
    onError: (error) => {
      if (isStaleVersionError(error)) {
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] });
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
      }
    },
  });
}

export function useTransitionDeck(defaultDeckId = '') {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      deckId,
      version,
      action,
    }: {
      deckId?: string;
      version: number;
      action: 'archive' | 'unarchive' | 'restore';
    }) => transitionDeck(deckId ?? defaultDeckId, version, action),
    onSuccess: (_data, variables) => {
      const targetId = variables.deckId ?? defaultDeckId;
      if (targetId) {
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', targetId] });
      }
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
    },
    onError: (error, variables) => {
      if (isStaleVersionError(error)) {
        const targetId = variables.deckId ?? defaultDeckId;
        if (targetId) {
          void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', targetId] });
        }
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
      }
    },
  });
}

export function useDeleteDeck() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ deckId, version }: { deckId: string; version: number }) =>
      deleteDeck(deckId, version),
    onSuccess: (_data, variables) => {
      void queryClient.invalidateQueries({
        queryKey: ['vocabulary', 'deck', variables.deckId],
      });
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
    },
    onError: (error, variables) => {
      if (isStaleVersionError(error)) {
        void queryClient.invalidateQueries({
          queryKey: ['vocabulary', 'deck', variables.deckId],
        });
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
      }
    },
  });
}

export function useCopyDeck() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      deckId,
      payload,
    }: {
      deckId: string;
      payload?: CopyDeckRequest;
    }) => copyDeck(deckId, payload),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] });
    },
  });
}

export function useCreateCard(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (payload: CardInputRequest) => createCard(deckId, payload),
    onSuccess: () => Promise.all([
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] }),
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] }),
    ]),
  });
}

export function useUpdateCard(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      cardId,
      contentVersion,
      payload,
    }: {
      cardId: string;
      contentVersion: number;
      payload: CardInputRequest;
    }) => updateCard(deckId, cardId, contentVersion, payload),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] }),
    onError: (error) => {
      if (isStaleVersionError(error)) {
        void queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] });
      }
    },
  });
}

export function useDeleteCard(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (cardId: string) => deleteCard(deckId, cardId),
    onSuccess: () => Promise.all([
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] }),
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] }),
    ]),
  });
}

export function useRestoreCard(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (cardId: string) => restoreCard(deckId, cardId),
    onSuccess: () => Promise.all([
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] }),
      queryClient.invalidateQueries({ queryKey: ['vocabulary', 'my-decks'] }),
    ]),
  });
}

export function useReorderCards(deckId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (cardIds: string[]) => reorderCards(deckId, cardIds),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['vocabulary', 'deck', deckId] }),
  });
}
