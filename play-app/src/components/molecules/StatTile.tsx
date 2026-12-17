import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Icon, IconName, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface StatTileProps {
  label: string;
  value: string;
  icon: IconName;
  tone?: 'default' | 'reward' | 'streak' | 'levelUp';
}

const toneBackgrounds = {
  default: colors.card,
  reward: colors.rewardTint,
  streak: colors.streak,
  levelUp: colors.levelUp,
} as const;

export function StatTile({
  label,
  value,
  icon,
  tone = 'default',
}: StatTileProps) {
  return (
    <View
      accessible
      accessibilityLabel={`${label}: ${value}`}
      style={[
        styles.tile,
        { backgroundColor: toneBackgrounds[tone] },
        shadows.brutalSm,
      ]}
    >
      <View style={styles.topRow}>
        <Icon name={icon} size={18} color={colors.inkPrimary} />
        <Text variant="caption" style={styles.label}>
          {label}
        </Text>
      </View>
      <Text variant="h2" style={styles.value}>
        {value}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  tile: {
    flex: 1,
    minWidth: 140,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.lg,
    padding: spacing.md,
    gap: spacing.xs,
  },
  topRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
  },
  label: {
    color: colors.inkPrimary,
  },
  value: {
    color: colors.inkPrimary,
  },
});
