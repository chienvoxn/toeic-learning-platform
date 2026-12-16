import React from 'react';
import { StyleSheet, ViewStyle } from 'react-native';
import { borderWidths, colors, radii, spacing } from '@/theme';
import { PressableBrutal } from './HardShadow';
import { Icon, IconName } from './Icon';

export interface IconButtonProps {
  name: IconName;
  onPress: () => void;
  accessibilityLabel: string;
  size?: number;
  color?: string;
  disabled?: boolean;
  testID?: string;
  style?: ViewStyle;
}

export function IconButton({
  name,
  onPress,
  accessibilityLabel,
  size = 20,
  color = colors.inkPrimary,
  disabled = false,
  testID,
  style,
}: IconButtonProps) {
  return (
    <PressableBrutal
      onPress={onPress}
      disabled={disabled}
      offset={2}
      shadowColor={colors.inkPrimary}
      borderRadius={radii.button}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      testID={testID}
      style={style}
      contentStyle={[styles.button, disabled && styles.disabled]}
    >
      <Icon name={name} size={size} color={color} />
    </PressableBrutal>
  );
}

const styles = StyleSheet.create({
  button: {
    minWidth: spacing.huge,
    minHeight: spacing.huge,
    backgroundColor: colors.surface,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    borderRadius: radii.button,
    alignItems: 'center',
    justifyContent: 'center',
  },
  disabled: {
    opacity: 0.5,
  },
});
