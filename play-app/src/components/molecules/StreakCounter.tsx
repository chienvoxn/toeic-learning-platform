import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Icon, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface StreakCounterProps {
  currentStreak: number;
  longestStreak?: number;
}

export function StreakCounter({ currentStreak, longestStreak }: StreakCounterProps) {
  const active = currentStreak > 0;
  const label = `Chuỗi ${currentStreak} ngày${
    longestStreak !== undefined ? `, kỷ lục ${longestStreak} ngày` : ''
  }`;

  return (
    <View
      accessible
      accessibilityLabel={label}
      style={[
        styles.container,
        active ? styles.active : styles.inactive,
        shadows.brutalSm,
      ]}
    >
      <Icon
        name="flame"
        size={18}
        color={active ? colors.streakStrong : colors.mutedForeground}
      />
      <Text variant="label" tone={active ? 'streak' : 'muted'}>
        {currentStreak} ngày
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.pill,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.xs,
    alignSelf: 'flex-start',
  },
  active: {
    backgroundColor: colors.streak,
  },
  inactive: {
    backgroundColor: colors.muted,
  },
});
