import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { DeckSummaryCard } from '@/components/molecules';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface DeckListItem {
  deckId: string;
  title: string;
  description?: string;
  cefrLevel: string;
  totalCards: number;
  newCards: number;
  dueCards: number;
  longTermCards: number;
  reviewCards: number;
}

export interface DeckListProps {
  decks: DeckListItem[];
  onSelectDeck: (deckId: string) => void;
  emptyMessage?: string;
}

export function DeckList({
  decks,
  onSelectDeck,
  emptyMessage = 'Chưa có bộ từ vựng nào.',
}: DeckListProps) {
  if (decks.length === 0) {
    return (
      <View style={styles.emptyBox}>
        <Text variant="body" tone="muted">
          {emptyMessage}
        </Text>
      </View>
    );
  }

  return (
    <View style={styles.list}>
      {decks.map((deck) => (
        <DeckSummaryCard
          key={deck.deckId}
          title={deck.title}
          description={deck.description}
          cefrLevel={deck.cefrLevel}
          totalCards={deck.totalCards}
          newCards={deck.newCards}
          dueCards={deck.dueCards}
          longTermCards={deck.longTermCards}
          reviewCards={deck.reviewCards}
          onPress={() => onSelectDeck(deck.deckId)}
        />
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  list: {
    gap: spacing.md,
  },
  emptyBox: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.borderSubtle,
    borderRadius: radii.lg,
    padding: spacing.xl,
    alignItems: 'center',
  },
});
