import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Icon, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface XpChipProps {
  xp: number;
  label?: string;
}

export function XpChip({ xp, label = 'XP' }: XpChipProps) {
  return (
    <View
      accessible
      accessibilityLabel={`${xp} ${label}`}
      style={[styles.container, shadows.brutalSm]}
    >
      <Icon name="sparkles" size={16} color={colors.foreground} />
      <Text variant="label">
        {xp} {label}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
    backgroundColor: colors.reward,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.pill,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.xs,
    alignSelf: 'flex-start',
  },
});
