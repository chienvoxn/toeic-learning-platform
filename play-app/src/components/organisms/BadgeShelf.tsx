import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, Icon, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface EarnedBadgeItem {
  code: string;
  awardedAt: string;
}

export interface BadgeShelfProps {
  badges: EarnedBadgeItem[];
}

export function BadgeShelf({ badges }: BadgeShelfProps) {
  return (
    <View style={[styles.container, shadows.brutalSm]}>
      <View style={styles.header}>
        <View style={styles.titleRow}>
          <Icon name="ribbon" size={20} color={colors.foreground} />
          <Text variant="h3">Huy hiệu đã đạt</Text>
        </View>
        <Badge label={`${badges.length}`} tone="reward" />
      </View>

      {badges.length === 0 ? (
        <Text variant="body" tone="muted">
          Chưa có huy hiệu nào. Hoàn thành bài học để mở khóa huy hiệu đầu tiên!
        </Text>
      ) : (
        <View style={styles.grid}>
          {badges.map((item) => (
            <Badge
              key={item.code}
              label={item.code}
              tone="reward"
              accessibilityLabel={`Huy hiệu ${item.code}`}
            />
          ))}
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.lg,
    gap: spacing.md,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  titleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.sm,
  },
  grid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
  },
});
