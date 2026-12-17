import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Badge, Button, LipSurface, Text } from '@/components/atoms';
import { spacing } from '@/theme';

export interface MyDeckCardProps {
  deckId: string;
  title: string;
  description?: string;
  category: string;
  cefrLevel: string;
  totalCards: number;
  status?: string;
  onPress: (deckId: string) => void;
  onRestore?: (deckId: string) => void;
  isRestoring?: boolean;
}

const STATUS_LABELS: Record<string, string> = {
  ACTIVE: 'Đang dùng',
  ARCHIVED: 'Lưu trữ',
  DELETED: 'Thùng rác',
  REMOVED: 'Đã bị gỡ',
};

export function MyDeckCard({
  deckId,
  title,
  description,
  category,
  cefrLevel,
  totalCards,
  status = 'ACTIVE',
  onPress,
  onRestore,
  isRestoring = false,
}: MyDeckCardProps) {
  const statusLabel = STATUS_LABELS[status] ?? status;

  return (
    <LipSurface style={styles.surface}>
      <Pressable
        onPress={() => onPress(deckId)}
        accessibilityRole="button"
        accessibilityLabel={`Mở bộ từ ${title}`}
        style={styles.pressable}
      >
        <View style={styles.headerRow}>
          <Text variant="h3" style={styles.title}>
            {title}
          </Text>
          <Badge label="Riêng tư" tone="primary" />
        </View>

        {description ? (
          <Text variant="body" tone="muted" numberOfLines={2}>
            {description}
          </Text>
        ) : null}

        <View style={styles.metaRow}>
          <Badge label={category} />
          <Badge label={cefrLevel} tone="levelUp" />
          <Badge label={`${totalCards} thẻ`} />
          <Badge label={statusLabel} tone={status === 'DELETED' ? 'warning' : 'success'} />
        </View>
      </Pressable>

      {status === 'DELETED' && onRestore ? (
        <View style={styles.actionsRow}>
          <Button
            label={isRestoring ? 'Đang khôi phục...' : 'Khôi phục'}
            onPress={() => onRestore(deckId)}
            disabled={isRestoring}
            variant="secondary"
            accessibilityLabel={`Khôi phục bộ từ ${title}`}
          />
        </View>
      ) : null}
    </LipSurface>
  );
}

const styles = StyleSheet.create({
  surface: {
    padding: spacing.lg,
    gap: spacing.sm,
  },
  pressable: {
    minHeight: spacing.xxxl + spacing.lg,
    gap: spacing.xs,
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
  metaRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
    marginTop: spacing.xs,
  },
  actionsRow: {
    marginTop: spacing.xs,
  },
});
