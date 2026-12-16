import React from 'react';
import { Text as RNText, StyleSheet, TextProps as RNTextProps } from 'react-native';
import { colors, typography } from '@/theme';

export type TextVariant =
  | 'display'
  | 'h1'
  | 'h2'
  | 'h3'
  | 'body'
  | 'bodyBold'
  | 'caption'
  | 'label';

export type TextTone = 'default' | 'muted' | 'danger' | 'reward' | 'streak';

export interface TextProps extends RNTextProps {
  variant?: TextVariant;
  tone?: TextTone;
  children: React.ReactNode;
}

const variantStyles = StyleSheet.create({
  display: {
    fontSize: typography.fontSize.display,
    lineHeight: typography.lineHeight.display,
    fontWeight: typography.fontWeight.extrabold,
  },
  h1: {
    fontSize: typography.fontSize.xxl,
    lineHeight: typography.lineHeight.xxl,
    fontWeight: typography.fontWeight.extrabold,
  },
  h2: {
    fontSize: typography.fontSize.xl,
    lineHeight: typography.lineHeight.xl,
    fontWeight: typography.fontWeight.bold,
  },
  h3: {
    fontSize: typography.fontSize.lg,
    lineHeight: typography.lineHeight.lg,
    fontWeight: typography.fontWeight.bold,
  },
  body: {
    fontSize: typography.fontSize.md,
    lineHeight: typography.lineHeight.md,
    fontWeight: typography.fontWeight.regular,
  },
  bodyBold: {
    fontSize: typography.fontSize.md,
    lineHeight: typography.lineHeight.md,
    fontWeight: typography.fontWeight.semibold,
  },
  caption: {
    fontSize: typography.fontSize.xs,
    lineHeight: typography.lineHeight.xs,
    fontWeight: typography.fontWeight.medium,
  },
  label: {
    fontSize: typography.fontSize.sm,
    lineHeight: typography.lineHeight.sm,
    fontWeight: typography.fontWeight.bold,
  },
});

const toneStyles = StyleSheet.create({
  default: { color: colors.foreground },
  muted: { color: colors.mutedForeground },
  danger: { color: colors.foreground },
  reward: { color: colors.foreground },
  streak: { color: colors.streakStrong },
});

export function Text({
  variant = 'body',
  tone = 'default',
  style,
  children,
  ...rest
}: TextProps) {
  return (
    <RNText style={[variantStyles[variant], toneStyles[tone], style]} {...rest}>
      {children}
    </RNText>
  );
}
