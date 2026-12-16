import React from 'react';
import { StyleSheet, View } from 'react-native';
import { borderWidths, colors, radii, spacing } from '@/theme';
import { Text } from './Text';

export interface AvatarProps {
  initials: string;
  size?: 'sm' | 'md' | 'lg';
  accessibilityLabel?: string;
}

const sizeMap = {
  sm: spacing.xxxl,
  md: spacing.huge,
  lg: spacing.huge + spacing.md,
} as const;

export function Avatar({
  initials,
  size = 'md',
  accessibilityLabel,
}: AvatarProps) {
  const dimension = sizeMap[size];
  const display = initials.trim().slice(0, 2).toUpperCase() || 'U';

  return (
    <View
      accessible
      accessibilityRole="image"
      accessibilityLabel={accessibilityLabel ?? `Ảnh đại diện ${display}`}
      style={[
        styles.container,
        { width: dimension, height: dimension, borderRadius: radii.pill },
      ]}
    >
      <Text variant="label" style={styles.text}>
        {display}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    backgroundColor: colors.secondary,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    alignItems: 'center',
    justifyContent: 'center',
  },
  text: {
    color: colors.secondaryForeground,
  },
});
