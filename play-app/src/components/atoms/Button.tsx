import React from 'react';
import {
  ActivityIndicator,
  StyleSheet,
  ViewStyle,
} from 'react-native';
import { borderWidths, colors, radii, spacing } from '@/theme';
import { PressableBrutal } from './HardShadow';
import { Text } from './Text';

export type ButtonVariant = 'primary' | 'secondary' | 'outline' | 'destructive';

export interface ButtonProps {
  label: string;
  onPress: () => void;
  variant?: ButtonVariant;
  disabled?: boolean;
  loading?: boolean;
  accessibilityLabel?: string;
  testID?: string;
  style?: ViewStyle;
}

const variantConfig: Record<
  ButtonVariant,
  { bg: string; border: string; text: string; borderWidth: number; shadowOffset: number }
> = {
  primary: {
    bg: colors.accentPrimary,
    border: colors.inkPrimary,
    text: colors.primaryForeground,
    borderWidth: borderWidths.base,
    shadowOffset: 3,
  },
  secondary: {
    bg: colors.surface,
    border: colors.inkPrimary,
    text: colors.inkPrimary,
    borderWidth: borderWidths.thin,
    shadowOffset: 2,
  },
  outline: {
    bg: colors.surface,
    border: colors.inkPrimary,
    text: colors.inkPrimary,
    borderWidth: borderWidths.thin,
    shadowOffset: 2,
  },
  destructive: {
    bg: colors.srsAgainTint,
    border: colors.srsAgain,
    text: colors.srsAgain,
    borderWidth: borderWidths.thin,
    shadowOffset: 2,
  },
};

export function Button({
  label,
  onPress,
  variant = 'primary',
  disabled = false,
  loading = false,
  accessibilityLabel,
  testID,
  style,
}: ButtonProps) {
  const isDisabled = disabled || loading;
  const cfg = variantConfig[variant];

  return (
    <PressableBrutal
      onPress={onPress}
      disabled={isDisabled}
      offset={cfg.shadowOffset}
      shadowColor={cfg.border}
      borderRadius={radii.button}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? label}
      accessibilityState={{ disabled: isDisabled, busy: loading }}
      testID={testID}
      style={style}
      contentStyle={[
        styles.base,
        {
          backgroundColor: cfg.bg,
          borderColor: cfg.border,
          borderWidth: cfg.borderWidth,
        },
        isDisabled && styles.disabled,
      ]}
    >
      {loading ? (
        <ActivityIndicator
          size="small"
          color={cfg.text}
          accessibilityLabel="Đang tải"
        />
      ) : (
        <Text variant="label" style={[styles.label, { color: cfg.text }]}>
          {label}
        </Text>
      )}
    </PressableBrutal>
  );
}

const styles = StyleSheet.create({
  base: {
    minHeight: 48,
    paddingHorizontal: spacing.xl,
    paddingVertical: spacing.md,
    borderRadius: radii.button,
    alignItems: 'center',
    justifyContent: 'center',
  },
  disabled: {
    opacity: 0.55,
  },
  label: {
    fontWeight: '700',
  },
});
