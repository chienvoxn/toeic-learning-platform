import React from 'react';
import { StyleSheet, ViewStyle } from 'react-native';
import { colors, radii, spacing } from '@/theme';
import { Icon, IconName } from './Icon';
import { LipButton } from './LipButton';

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
    <LipButton
      onPress={onPress}
      disabled={disabled}
      fillColor={colors.surface}
      borderColor={colors.borderNeutral}
      lipColor={colors.borderLipNeutral}
      radius={radii.button}
      minHeight={spacing.huge}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      testID={testID}
      style={[styles.button, style]}
    >
      <Icon name={name} size={size} color={color} />
    </LipButton>
  );
}

const styles = StyleSheet.create({
  button: {
    minWidth: spacing.huge,
    paddingHorizontal: spacing.none,
    paddingVertical: spacing.none,
  },
});
