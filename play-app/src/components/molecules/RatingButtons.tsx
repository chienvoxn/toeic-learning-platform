import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export type RatingValue = 'AGAIN' | 'HARD' | 'GOOD' | 'EASY';

export interface RatingOption {
  rating: RatingValue;
  label: string;
  intervalLabel: string;
  shortcut: string;
}

export interface RatingButtonsProps {
  options: RatingOption[];
  onRate: (rating: RatingValue) => void;
  disabled?: boolean;
}

const TONE_BY_RATING: Record<RatingValue, string> = {
  AGAIN: colors.destructive,
  HARD: colors.warning,
  GOOD: colors.success,
  EASY: colors.secondary,
};

export function RatingButtons({
  options,
  onRate,
  disabled = false,
}: RatingButtonsProps) {
  return (
    <View style={styles.container} accessibilityRole="radiogroup">
      {options.map((opt) => (
        <Pressable
          key={opt.rating}
          onPress={() => onRate(opt.rating)}
          disabled={disabled}
          accessibilityRole="button"
          accessibilityLabel={`Đánh giá ${opt.label}, lặp lại sau ${opt.intervalLabel}`}
          accessibilityState={{ disabled }}
          style={({ pressed }) => [
            styles.button,
            shadows.subtle,
            { backgroundColor: TONE_BY_RATING[opt.rating] },
            disabled && styles.disabled,
            pressed && !disabled && styles.pressed,
          ]}
        >
          <Text variant="label">{opt.label}</Text>
          <Text variant="caption" tone="muted">
            {opt.intervalLabel}
          </Text>
        </Pressable>
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
  },
  button: {
    flex: 1,
    minWidth: '45%',
    minHeight: spacing.huge,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.lg,
    paddingVertical: spacing.sm,
    paddingHorizontal: spacing.md,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.xxs,
  },
  pressed: {
    opacity: 0.85,
  },
  disabled: {
    opacity: 0.5,
  },
});
