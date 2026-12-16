import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, HardShadow, Icon, Text } from '@/components/atoms';
import { getBadgeDisplayName } from '@/lib/badgeNames';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface EarnedBadgeItem {
  code: string;
  awardedAt: string;
}

export interface BadgeShelfProps {
  badges: EarnedBadgeItem[];
}

export function BadgeShelf({ badges }: BadgeShelfProps) {
  return (
    <HardShadow offset={2} borderRadius={radii.card}>
      <View style={styles.container}>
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
          {badges.map((item) => {
            const label = getBadgeDisplayName(item.code);
            return (
              <Badge
                key={item.code}
                label={label}
                tone="reward"
                accessibilityLabel={`Huy hiệu ${label}`}
              />
            );
          })}
        </View>
      )}
      </View>
    </HardShadow>
  );
}

const styles = StyleSheet.create({
  container: {
    backgroundColor: colors.surface,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    borderRadius: radii.card,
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
