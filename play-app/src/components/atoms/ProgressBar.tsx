import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet, View, ViewStyle } from 'react-native';
import { colors, radii } from '@/theme';
import { useReduceMotion } from '@/lib/reduceMotion';

export interface ProgressBarProps {
  value: number;
  max: number;
  fillColor?: string;
  accessibilityLabel?: string;
  style?: ViewStyle;
  testID?: string;
}

/**
 * DS2 Gamified Progress Bar:
 * 14px pill track, animated spring fill with top sheen highlight.
 */
export function ProgressBar({
  value,
  max,
  fillColor = colors.progressFill,
  accessibilityLabel,
  style,
  testID,
}: ProgressBarProps) {
  const reduceMotion = useReduceMotion();
  const safeMax = max > 0 ? max : 1;
  const clamped = Math.max(0, Math.min(value, safeMax));
  const targetRatio = clamped / safeMax;
  const percent = Math.round(targetRatio * 100);

  const animatedRatio = useRef(new Animated.Value(targetRatio)).current;

  useEffect(() => {
    if (reduceMotion) {
      animatedRatio.setValue(targetRatio);
    } else {
      Animated.spring(animatedRatio, {
        toValue: targetRatio,
        tension: 65,
        friction: 10,
        useNativeDriver: false,
      }).start();
    }
  }, [targetRatio, reduceMotion, animatedRatio]);

  const widthInterpolated = animatedRatio.interpolate({
    inputRange: [0, 1],
    outputRange: ['0%', '100%'],
  });

  return (
    <View
      testID={testID}
      accessible
      accessibilityRole="progressbar"
      accessibilityLabel={accessibilityLabel ?? `Tiến độ ${percent}%`}
      accessibilityValue={{ min: 0, max: safeMax, now: clamped }}
      style={[styles.track, style]}
    >
      <Animated.View
        style={[
          styles.fill,
          { width: widthInterpolated, backgroundColor: fillColor },
        ]}
      >
        {percent > 0 ? <View style={styles.sheen} testID="progress-sheen" /> : null}
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  track: {
    height: 14,
    width: '100%',
    backgroundColor: colors.progressTrack,
    borderRadius: radii.pill,
    overflow: 'hidden',
  },
  fill: {
    height: '100%',
    borderRadius: radii.pill,
    overflow: 'hidden',
  },
  sheen: {
    position: 'absolute',
    top: 3,
    left: 6,
    right: 6,
    height: 3,
    borderRadius: radii.pill,
    backgroundColor: colors.progressSheen,
  },
});
