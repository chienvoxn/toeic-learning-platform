import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet } from 'react-native';
import { GamificationPill } from '@/components/atoms';
import { useReduceMotion } from '@/lib/reduceMotion';

export interface XpGainToastProps {
  xpDelta: number;
  leveledUpTo?: number | null;
  reduceMotion?: boolean;
  onDismiss?: () => void;
}

/**
 * DS2 Floating '+N XP' micro-toast above the progress bar.
 * Only renders when server reports a positive XP delta.
 */
export function XpGainToast({ xpDelta, reduceMotion: reduceMotionProp }: XpGainToastProps) {
  const osReduceMotion = useReduceMotion();
  const reduceMotion = reduceMotionProp ?? osReduceMotion;
  const translateY = useRef(new Animated.Value(reduceMotion ? 0 : 8)).current;
  const opacity = useRef(new Animated.Value(reduceMotion ? 1 : 0)).current;

  useEffect(() => {
    if (xpDelta <= 0) return;
    if (reduceMotion) {
      translateY.setValue(0);
      opacity.setValue(1);
      return;
    }
    translateY.setValue(8);
    opacity.setValue(0);
    Animated.parallel([
      Animated.spring(translateY, {
        toValue: 0,
        tension: 90,
        friction: 8,
        useNativeDriver: true,
      }),
      Animated.timing(opacity, {
        toValue: 1,
        duration: 150,
        useNativeDriver: true,
      }),
    ]).start();
  }, [xpDelta, reduceMotion, translateY, opacity]);

  if (xpDelta <= 0) {
    return null;
  }

  return (
    <Animated.View
      style={[
        styles.container,
        {
          opacity,
          transform: [{ translateY }],
        },
      ]}
      accessibilityLiveRegion="polite"
      accessibilityLabel={`+${xpDelta} XP`}
      testID="xp-gain-toast"
    >
      <GamificationPill icon="flash" label={`+${xpDelta} XP`} />
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    alignSelf: 'center',
    zIndex: 10,
  },
});

