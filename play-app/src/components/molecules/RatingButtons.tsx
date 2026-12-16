import React from 'react';
import { StyleSheet, View } from 'react-native';
import { PressableBrutal, Text } from '@/components/atoms';
import { borderWidths, colors, radii, spacing } from '@/theme';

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

const SRS_STYLE_BY_RATING: Record<
  RatingValue,
  { text: string; border: string; tint: string }
> = {
  AGAIN: {
    text: colors.srsAgain,
    border: colors.srsAgain,
    tint: colors.srsAgainTint,
  },
  HARD: {
    text: colors.srsHard,
    border: colors.srsHard,
    tint: colors.srsHardTint,
  },
  GOOD: {
    text: colors.srsGood,
    border: colors.srsGood,
    tint: colors.srsGoodTint,
  },
  EASY: {
    text: colors.srsEasy,
    border: colors.srsEasy,
    tint: colors.srsEasyTint,
  },
};

export function RatingButtons({
  options,
  onRate,
  disabled = false,
}: RatingButtonsProps) {
  return (
    <View style={styles.container} accessibilityRole="radiogroup">
      {options.map((opt) => {
        const srs = SRS_STYLE_BY_RATING[opt.rating];
        return (
          <PressableBrutal
            key={opt.rating}
            onPress={() => onRate(opt.rating)}
            disabled={disabled}
            offset={2}
            shadowColor={srs.border}
            borderRadius={radii.button}
            accessibilityRole="button"
            accessibilityLabel={`Đánh giá ${opt.label}, lặp lại sau ${opt.intervalLabel}`}
            accessibilityState={{ disabled }}
            style={styles.buttonWrapper}
            contentStyle={[
              styles.button,
              {
                backgroundColor: srs.tint,
                borderColor: srs.border,
              },
              disabled && styles.disabled,
            ]}
          >
            <Text variant="label" style={{ color: srs.text }}>
              {opt.label}
            </Text>
            <Text variant="mono" style={{ color: srs.text }}>
              {opt.intervalLabel}
            </Text>
          </PressableBrutal>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    gap: spacing.sm,
    width: '100%',
  },
  buttonWrapper: {
    flex: 1,
  },
  button: {
    minHeight: spacing.huge,
    borderWidth: borderWidths.thin,
    borderRadius: radii.button,
    paddingVertical: spacing.sm,
    paddingHorizontal: spacing.xs,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.xs,
  },
  disabled: {
    opacity: 0.5,
  },
});
