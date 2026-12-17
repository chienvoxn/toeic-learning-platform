import React from 'react';
import { StyleSheet, View } from 'react-native';
import { LipSurface, Text } from '@/components/atoms';
import { MyDeckCard } from '@/components/molecules';
import { spacing } from '@/theme';

export interface MyDeckListItem {
  deckId: string;
  title: string;
  description?: string;
  category: string;
  cefrLevel: string;
  totalCards: number;
  status?: string;
}

export interface MyDeckListProps {
  decks: MyDeckListItem[];
  emptyMessage?: string;
  onSelectDeck: (deckId: string) => void;
  onRestoreDeck?: (deckId: string) => void;
  restoringDeckId?: string | null;
}

export function MyDeckList({
  decks,
  emptyMessage = 'Bạn chưa có bộ từ vựng nào.',
  onSelectDeck,
  onRestoreDeck,
  restoringDeckId = null,
}: MyDeckListProps) {
  if (decks.length === 0) {
    return (
      <LipSurface style={styles.emptySurface}>
        <Text variant="body" tone="muted">
          {emptyMessage}
        </Text>
      </LipSurface>
    );
  }

  return (
    <View style={styles.list}>
      {decks.map((deck) => (
        <MyDeckCard
          key={deck.deckId}
          deckId={deck.deckId}
          title={deck.title}
          description={deck.description}
          category={deck.category}
          cefrLevel={deck.cefrLevel}
          totalCards={deck.totalCards}
          status={deck.status}
          onPress={onSelectDeck}
          onRestore={onRestoreDeck}
          isRestoring={restoringDeckId === deck.deckId}
        />
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  list: {
    gap: spacing.md,
  },
  emptySurface: {
    padding: spacing.lg,
  },
});
