import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, Button, LipSurface, Text } from '@/components/atoms';
import { spacing } from '@/theme';

export interface CardEditorItem {
  cardId: string;
  englishWord: string;
  ipa?: string;
  partOfSpeech?: string;
  vietnameseMeaning: string;
  exampleSentenceEn?: string;
  exampleSentenceVi?: string;
  toeicTip?: string | null;
  deletedAt?: string | null;
  contentVersion?: number;
  version: number;
}

export interface CardEditorListProps {
  cards: CardEditorItem[];
  onEditCard: (card: CardEditorItem) => void;
  onDeleteCard: (cardId: string) => void;
  onRestoreCard: (cardId: string) => void;
  onMoveCard: (cardId: string, offset: -1 | 1) => void;
  isReordering: boolean;
  busyCardId?: string | null;
}

export function CardEditorList({
  cards,
  onEditCard,
  onDeleteCard,
  onRestoreCard,
  onMoveCard,
  isReordering,
  busyCardId = null,
}: CardEditorListProps) {
  if (cards.length === 0) {
    return (
      <LipSurface style={styles.emptySurface}>
        <Text variant="body" tone="muted">
          Chưa có thẻ từ vựng nào trong bộ này. Hãy thêm thẻ đầu tiên!
        </Text>
      </LipSurface>
    );
  }

  const activeCards = cards.filter((card) => !card.deletedAt);
  const activeIndices = new Map(activeCards.map((card, index) => [card.cardId, index]));
  return (
    <View style={styles.list}>
      {cards.map((card) => {
        const isDeleted = Boolean(card.deletedAt);
        const isBusy = busyCardId === card.cardId;
        const activeIndex = activeIndices.get(card.cardId) ?? -1;

        return (
          <LipSurface key={card.cardId} style={styles.card}>
            <View style={styles.headerRow}>
              <Text variant="h3" style={styles.word}>
                {card.englishWord}
              </Text>
              {isDeleted ? <Badge label="Đã xóa" tone="warning" /> : null}
            </View>

            {card.ipa || card.partOfSpeech ? (
              <Text variant="caption" tone="muted">
                {[card.ipa, card.partOfSpeech].filter(Boolean).join(' · ')}
              </Text>
            ) : null}

            <Text variant="body">{card.vietnameseMeaning}</Text>

            {card.exampleSentenceEn ? (
              <Text variant="caption" tone="muted">
                {card.exampleSentenceEn}
              </Text>
            ) : null}

            <View style={styles.actionsRow}>
              {isDeleted ? (
                <Button
                  label={isBusy ? 'Đang khôi phục...' : 'Khôi phục thẻ'}
                  onPress={() => onRestoreCard(card.cardId)}
                  disabled={isBusy}
                  variant="secondary"
                  accessibilityLabel={`Khôi phục thẻ ${card.englishWord}`}
                />
              ) : (
                <>
                  <Button label="Lên" variant="outline"
                    accessibilityLabel={`Di chuyển ${card.englishWord} lên`}
                    disabled={activeIndex <= 0 || isReordering || busyCardId !== null}
                    onPress={() => onMoveCard(card.cardId, -1)}
                  />
                  <Button label="Xuống" variant="outline"
                    accessibilityLabel={`Di chuyển ${card.englishWord} xuống`}
                    disabled={activeIndex >= activeCards.length - 1 || isReordering || busyCardId !== null}
                    onPress={() => onMoveCard(card.cardId, 1)}
                  />
                  <Button
                    label="Sửa"
                    onPress={() => onEditCard(card)}
                    disabled={isBusy}
                    variant="secondary"
                    accessibilityLabel={`Sửa thẻ ${card.englishWord}`}
                  />
                  <Button
                    label={isBusy ? 'Đang xóa...' : 'Xóa'}
                    onPress={() => onDeleteCard(card.cardId)}
                    disabled={isBusy}
                    variant="outline"
                    accessibilityLabel={`Xóa thẻ ${card.englishWord}`}
                  />
                </>
              )}
            </View>
          </LipSurface>
        );
      })}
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
  card: {
    padding: spacing.lg,
    gap: spacing.xs,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: spacing.sm,
  },
  word: {
    flex: 1,
  },
  actionsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
    marginTop: spacing.sm,
  },
});
