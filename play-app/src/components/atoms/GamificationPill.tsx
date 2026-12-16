import React from 'react';
import { StyleSheet, View, ViewStyle, StyleProp } from 'react-native';
import { colors, radii, spacing, typography } from '@/theme';
import { Icon, IconName } from './Icon';
import { Text } from './Text';

export interface GamificationPillProps {
  icon: IconName;
  label: string;
  backgroundColor?: string;
  textColor?: string;
  iconColor?: string;
  accessibilityLabel?: string;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/**
 * DS2 Gamification Pill:
 * Rounded capsule (accentRewardTint background, accentRewardLip bold text) with vector icon.
 */
export function GamificationPill({
  icon,
  label,
  backgroundColor = colors.accentRewardTint,
  textColor = colors.accentRewardLip,
  iconColor = colors.accentReward,
  accessibilityLabel,
  style,
  testID,
}: GamificationPillProps) {
  return (
    <View
      testID={testID}
      accessible
      accessibilityLabel={accessibilityLabel ?? label}
      style={[styles.pill, { backgroundColor }, style]}
    >
      <Icon name={icon} size={16} color={iconColor} />
      <Text
        variant="caption"
        style={[styles.label, { color: textColor }]}
      >
        {label}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.xs,
    borderRadius: radii.pill,
  },
  label: {
    fontFamily: typography.fontFamily.heading,
    fontWeight: typography.fontWeight.bold,
  },
});
