import React from 'react';
import { StyleSheet, View } from 'react-native';
import { LipButton, Text } from '@/components/atoms';
import { colors, radii, spacing, typography } from '@/theme';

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
  { fill: string; lip: string; text: string }
> = {
  AGAIN: {
    fill: colors.srsAgain,
    lip: colors.srsAgainLip,
    text: colors.primaryForeground,
  },
  HARD: {
    fill: colors.srsHard,
    lip: colors.srsHardLip,
    text: colors.primaryForeground,
  },
  GOOD: {
    fill: colors.srsGood,
    lip: colors.srsGoodLip,
    text: colors.primaryForeground,
  },
  EASY: {
    fill: colors.srsEasy,
    lip: colors.srsEasyLip,
    text: colors.primaryForeground,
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
          <View key={opt.rating} style={styles.buttonWrapper}>
            <LipButton
              onPress={() => onRate(opt.rating)}
              disabled={disabled}
              fillColor={srs.fill}
              lipColor={srs.lip}
              borderColor={srs.lip}
              radius={radii.button}
              minHeight={56}
              accessibilityRole="button"
              accessibilityLabel={`Đánh giá ${opt.label}, lặp lại sau ${opt.intervalLabel}`}
              style={styles.button}
            >
              <Text variant="label" style={[styles.labelText, { color: srs.text }]}>
                {opt.label}
              </Text>
              <Text variant="mono" style={[styles.intervalText, { color: srs.text }]}>
                {opt.intervalLabel}
              </Text>
            </LipButton>
          </View>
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
    paddingVertical: spacing.sm,
    paddingHorizontal: spacing.xs,
    gap: spacing.xs,
  },
  labelText: {
    fontFamily: typography.fontFamily.button,
    fontWeight: typography.fontWeight.extrabold,
    fontSize: typography.fontSize.caption,
  },
  intervalText: {
    fontSize: typography.fontSize.caption,
    opacity: 0.92,
  },
});
