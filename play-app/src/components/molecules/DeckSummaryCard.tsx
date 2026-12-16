import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Badge, ProgressBar, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface DeckSummaryCardProps {
  title: string;
  description?: string;
  cefrLevel: string;
  totalCards: number;
  newCards: number;
  dueCards: number;
  longTermCards: number;
  reviewCards: number;
  onPress: () => void;
}

export function DeckSummaryCard({
  title,
  description,
  cefrLevel,
  totalCards,
  newCards,
  dueCards,
  longTermCards,
  reviewCards,
  onPress,
}: DeckSummaryCardProps) {
  const masteredCount = Math.min(totalCards, longTermCards + reviewCards);

  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={`Bộ từ ${title}, trình độ ${cefrLevel}, ${newCards} thẻ mới, ${dueCards} thẻ đến hạn`}
      style={({ pressed }) => [
        styles.card,
        shadows.brutal,
        pressed && styles.pressed,
      ]}
    >
      <View style={styles.headerRow}>
        <Text variant="h3" style={styles.title}>
          {title}
        </Text>
        <Badge label={cefrLevel} tone="levelUp" />
      </View>

      {description ? (
        <Text variant="caption" tone="muted" numberOfLines={2}>
          {description}
        </Text>
      ) : null}

      <View style={styles.countsRow}>
        <Badge label={`Mới: ${newCards}`} tone="primary" />
        <Badge label={`Đến hạn: ${dueCards}`} tone="warning" />
        <Badge label={`Tổng: ${totalCards}`} />
      </View>

      <View style={styles.progressSection}>
        <View style={styles.progressLabels}>
          <Text variant="caption" tone="muted">
            Tiến độ ghi nhớ
          </Text>
          <Text variant="caption">
            {masteredCount}/{totalCards} thẻ
          </Text>
        </View>
        <ProgressBar
          value={masteredCount}
          max={Math.max(1, totalCards)}
          fillColor={colors.success}
          accessibilityLabel={`Tiến độ ${masteredCount} trên ${totalCards} thẻ`}
        />
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.lg,
    gap: spacing.sm,
    minHeight: spacing.huge,
  },
  pressed: {
    opacity: 0.9,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: spacing.sm,
  },
  title: {
    flex: 1,
  },
  countsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
  progressSection: {
    gap: spacing.xs,
    marginTop: spacing.xs,
  },
  progressLabels: {
    flexDirection: 'row',
    justifyContent: 'space-between',
  },
});
