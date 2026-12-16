import React, { useState } from 'react';
import {
  StyleSheet,
  TextInput as RNTextInput,
  TextInputProps as RNTextInputProps,
  View,
} from 'react-native';
import { borderWidths, colors, radii, spacing, typography } from '@/theme';
import { Text } from './Text';

export interface TextInputProps extends RNTextInputProps {
  label?: string;
  error?: string;
}

/**
 * DS2 Chunky Input Field:
 * 52px height, canvas -> surface on focus, 2px borderNeutral -> ring on focus, radius 16.
 * Keeps a stable element tree on focus so web/native focus is never lost.
 */
export function TextInput({
  label,
  error,
  accessibilityLabel,
  style,
  onFocus,
  onBlur,
  ...rest
}: TextInputProps) {
  const [focused, setFocused] = useState(false);

  return (
    <View style={styles.wrapper}>
      {label ? (
        <Text variant="label" style={styles.label}>
          {label}
        </Text>
      ) : null}
      <RNTextInput
        accessibilityLabel={accessibilityLabel ?? label}
        placeholderTextColor={colors.inkSecondary}
        onFocus={(e) => {
          setFocused(true);
          onFocus?.(e);
        }}
        onBlur={(e) => {
          setFocused(false);
          onBlur?.(e);
        }}
        style={[
          styles.input,
          focused && !error ? styles.inputFocused : null,
          error ? styles.inputError : null,
          style,
        ]}
        {...rest}
      />
      {error ? (
        <Text variant="caption" style={styles.errorText}>
          {error}
        </Text>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  wrapper: {
    gap: spacing.xs,
    width: '100%',
  },
  label: {
    color: colors.inkPrimary,
  },
  input: {
    height: 52,
    minHeight: 52,
    paddingHorizontal: spacing.lg,
    paddingVertical: spacing.sm,
    backgroundColor: colors.canvas,
    borderWidth: borderWidths.base,
    borderColor: colors.borderNeutral,
    borderRadius: radii.input,
    fontSize: typography.fontSize.body,
    fontFamily: typography.fontFamily.bodyRegular,
    color: colors.inkPrimary,
  },
  inputFocused: {
    backgroundColor: colors.surface,
    borderColor: colors.ring,
  },
  inputError: {
    backgroundColor: colors.surface,
    borderColor: colors.accentDanger,
  },
  errorText: {
    color: colors.accentDanger,
  },
});
