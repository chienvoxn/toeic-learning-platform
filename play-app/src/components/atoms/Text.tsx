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
  | 'transcript'
  | 'caption'
  | 'label'
  | 'mono';

export type TextTone = 'default' | 'muted' | 'danger' | 'reward' | 'streak' | 'accent';

export interface TextProps extends RNTextProps {
  variant?: TextVariant;
  tone?: TextTone;
  children: React.ReactNode;
}

const variantStyles = StyleSheet.create({
  display: {
    fontFamily: typography.fontFamily.display,
    fontSize: typography.fontSize.display,
    lineHeight: typography.lineHeight.display,
    letterSpacing: typography.letterSpacing.display,
    fontWeight: typography.fontWeight.bold,
  },
  h1: {
    fontFamily: typography.fontFamily.display,
    fontSize: typography.fontSize.xxl,
    lineHeight: typography.lineHeight.xxl,
    letterSpacing: typography.letterSpacing.display,
    fontWeight: typography.fontWeight.bold,
  },
  h2: {
    fontFamily: typography.fontFamily.display,
    fontSize: typography.fontSize.h2,
    lineHeight: typography.lineHeight.h2,
    fontWeight: typography.fontWeight.bold,
  },
  h3: {
    fontFamily: typography.fontFamily.bodySemiBold,
    fontSize: typography.fontSize.h2,
    lineHeight: typography.lineHeight.h2,
    fontWeight: typography.fontWeight.semibold,
  },
  body: {
    fontFamily: typography.fontFamily.bodyRegular,
    fontSize: typography.fontSize.body,
    lineHeight: typography.lineHeight.body,
    fontWeight: typography.fontWeight.regular,
  },
  bodyBold: {
    fontFamily: typography.fontFamily.bodySemiBold,
    fontSize: typography.fontSize.body,
    lineHeight: typography.lineHeight.body,
    fontWeight: typography.fontWeight.semibold,
  },
  transcript: {
    fontFamily: typography.fontFamily.bodyRegular,
    fontSize: typography.fontSize.transcript,
    lineHeight: typography.lineHeight.transcript,
    fontWeight: typography.fontWeight.regular,
  },
  caption: {
    fontFamily: typography.fontFamily.bodyMedium,
    fontSize: typography.fontSize.caption,
    lineHeight: typography.lineHeight.caption,
    fontWeight: typography.fontWeight.medium,
  },
  label: {
    fontFamily: typography.fontFamily.bodySemiBold,
    fontSize: typography.fontSize.caption,
    lineHeight: typography.lineHeight.caption,
    fontWeight: typography.fontWeight.semibold,
  },
  mono: {
    fontFamily: typography.fontFamily.mono,
    fontSize: typography.fontSize.caption,
    lineHeight: typography.lineHeight.caption,
    fontWeight: typography.fontWeight.regular,
    fontVariant: ['tabular-nums'],
  },
});

const toneStyles = StyleSheet.create({
  default: { color: colors.inkPrimary },
  muted: { color: colors.inkSecondary },
  danger: { color: colors.srsAgain },
  reward: { color: colors.inkPrimary },
  streak: { color: colors.streakStrong },
  accent: { color: colors.accentPrimary },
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
