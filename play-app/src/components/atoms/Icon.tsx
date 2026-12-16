import React from 'react';
import { Ionicons } from '@expo/vector-icons';
import { colors, typography } from '@/theme';

export type IconName = React.ComponentProps<typeof Ionicons>['name'];

export interface IconProps {
  name: IconName;
  size?: number;
  color?: string;
  accessibilityLabel?: string;
}

export function Icon({
  name,
  size = typography.fontSize.lg,
  color = colors.foreground,
  accessibilityLabel,
}: IconProps) {
  return (
    <Ionicons
      name={name}
      size={size}
      color={color}
      accessibilityLabel={accessibilityLabel}
      accessible={Boolean(accessibilityLabel)}
    />
  );
}
