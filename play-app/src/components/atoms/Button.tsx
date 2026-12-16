import React from 'react';
import { ActivityIndicator, StyleSheet, ViewStyle } from 'react-native';
import { colors, radii, spacing, typography } from '@/theme';
import { LipButton } from './LipButton';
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
  { bg: string; border: string; lip: string; text: string; uppercase?: boolean }
> = {
  primary: {
    bg: colors.brandPrimary,
    border: colors.brandPrimaryLip,
    lip: colors.brandPrimaryLip,
    text: colors.primaryForeground,
    uppercase: true,
  },
  secondary: {
    bg: colors.surface,
    border: colors.borderNeutral,
    lip: colors.borderLipNeutral,
    text: colors.brandSecondary,
  },
  outline: {
    bg: colors.surface,
    border: colors.borderNeutral,
    lip: colors.borderLipNeutral,
    text: colors.brandSecondary,
  },
  destructive: {
    bg: colors.accentDanger,
    border: colors.accentDangerLip,
    lip: colors.accentDangerLip,
    text: colors.primaryForeground,
    uppercase: true,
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
    <LipButton
      onPress={onPress}
      disabled={isDisabled}
      fillColor={cfg.bg}
      borderColor={cfg.border}
      lipColor={cfg.lip}
      radius={radii.button}
      minHeight={52}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? label}
      testID={testID}
      style={[styles.base, style]}
    >
      {loading ? (
        <ActivityIndicator
          size="small"
          color={cfg.text}
          accessibilityLabel="Đang tải"
        />
      ) : (
        <Text
          variant="label"
          style={[
            styles.label,
            { color: isDisabled ? colors.inkSecondary : cfg.text },
            cfg.uppercase ? styles.uppercase : null,
          ]}
        >
          {label}
        </Text>
      )}
    </LipButton>
  );
}

const styles = StyleSheet.create({
  base: {
    paddingHorizontal: spacing.xl,
    paddingVertical: spacing.md,
  },
  label: {
    fontFamily: typography.fontFamily.button,
    fontSize: typography.fontSize.button,
    fontWeight: typography.fontWeight.extrabold,
    letterSpacing: typography.letterSpacing.button,
  },
  uppercase: {
    textTransform: 'uppercase',
  },
});
