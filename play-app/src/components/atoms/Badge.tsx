import React from 'react';
import { StyleSheet, View, ViewStyle } from 'react-native';
import { borderWidths, colors, radii, spacing } from '@/theme';
import { Text } from './Text';

export type BadgeTone = 'neutral' | 'primary' | 'success' | 'warning' | 'reward' | 'levelUp';

export interface BadgeProps {
  label: string;
  tone?: BadgeTone;
  accessibilityLabel?: string;
  style?: ViewStyle;
}

const toneBackgrounds: Record<BadgeTone, string> = {
  neutral: colors.muted,
  primary: colors.primary,
  success: colors.success,
  warning: colors.warning,
  reward: colors.reward,
  levelUp: colors.levelUp,
};

export function Badge({
  label,
  tone = 'neutral',
  accessibilityLabel,
  style,
}: BadgeProps) {
  return (
    <View
      accessible
      accessibilityLabel={accessibilityLabel ?? label}
      style={[styles.base, { backgroundColor: toneBackgrounds[tone] }, style]}
    >
      <Text variant="caption" style={styles.text}>
        {label}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  base: {
    paddingHorizontal: spacing.sm,
    paddingVertical: spacing.xs,
    borderRadius: radii.pill,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    alignSelf: 'flex-start',
  },
  text: {
    color: colors.foreground,
  },
});
