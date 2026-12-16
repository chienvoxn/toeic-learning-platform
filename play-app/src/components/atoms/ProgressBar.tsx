import React from 'react';
import { StyleSheet, View, ViewStyle } from 'react-native';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface ProgressBarProps {
  value: number;
  max: number;
  fillColor?: string;
  accessibilityLabel?: string;
  style?: ViewStyle;
}

export function ProgressBar({
  value,
  max,
  fillColor = colors.progressFill,
  accessibilityLabel,
  style,
}: ProgressBarProps) {
  const safeMax = max > 0 ? max : 1;
  const clamped = Math.max(0, Math.min(value, safeMax));
  const percent = Math.round((clamped / safeMax) * 100);

  return (
    <View
      accessible
      accessibilityRole="progressbar"
      accessibilityLabel={accessibilityLabel ?? `Tiến độ ${percent}%`}
      accessibilityValue={{ min: 0, max: safeMax, now: clamped }}
      style={[styles.track, style]}
    >
      <View
        style={[
          styles.fill,
          { width: `${percent}%`, backgroundColor: fillColor },
        ]}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  track: {
    height: spacing.md,
    width: '100%',
    backgroundColor: colors.progressTrack,
    borderRadius: radii.pill,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    overflow: 'hidden',
  },
  fill: {
    height: '100%',
    borderRadius: radii.pill,
  },
});
