import React, { useState } from 'react';
import {
  StyleSheet,
  TextInput as RNTextInput,
  TextInputProps as RNTextInputProps,
  View,
} from 'react-native';
import { borderWidths, colors, radii, spacing, typography } from '@/theme';
import { HardShadow } from './HardShadow';
import { Text } from './Text';

export interface TextInputProps extends RNTextInputProps {
  label?: string;
  error?: string;
}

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

  const inputElement = (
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
  );

  return (
    <View style={styles.wrapper}>
      {label ? (
        <Text variant="label" style={styles.label}>
          {label}
        </Text>
      ) : null}
      <HardShadow
        offset={focused && !error ? 2 : 0}
        shadowColor={focused && !error ? colors.accentPrimary : colors.transparent}
        borderRadius={radii.input}
      >
        {inputElement}
      </HardShadow>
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
    minHeight: 48,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.sm,
    backgroundColor: colors.surface,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    borderRadius: radii.input,
    fontSize: typography.fontSize.body,
    fontFamily: typography.fontFamily.bodyRegular,
    color: colors.inkPrimary,
  },
  inputFocused: {
    borderColor: colors.accentPrimary,
  },
  inputError: {
    borderColor: colors.srsAgain,
  },
  errorText: {
    color: colors.srsAgain,
  },
});
