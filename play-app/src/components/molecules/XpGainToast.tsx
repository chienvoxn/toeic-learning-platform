import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet } from 'react-native';
import { Icon, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface XpGainToastProps {
  xpDelta: number;
  leveledUpTo?: number | null;
  reduceMotion?: boolean;
}

export function XpGainToast({
  xpDelta,
  leveledUpTo,
  reduceMotion = false,
}: XpGainToastProps) {
  const scale = useRef(new Animated.Value(reduceMotion ? 1 : 0.9)).current;

  useEffect(() => {
    if (reduceMotion) {
      scale.setValue(1);
      return;
    }
    scale.setValue(0.9);
    Animated.spring(scale, {
      toValue: 1,
      friction: 6,
      useNativeDriver: false,
    }).start();
  }, [xpDelta, leveledUpTo, reduceMotion, scale]);

  if (xpDelta <= 0 && !leveledUpTo) {
    return null;
  }

  const label = leveledUpTo
    ? `+${xpDelta} XP · Lên cấp ${leveledUpTo}!`
    : `+${xpDelta} XP`;

  return (
    <Animated.View
      style={[
        styles.toast,
        shadows.subtle,
        leveledUpTo ? styles.levelUpToast : styles.xpToast,
        { transform: [{ scale }] },
      ]}
      accessibilityLiveRegion="polite"
      accessibilityLabel={label}
    >
      <Icon
        name={leveledUpTo ? 'trophy' : 'flash'}
        size={18}
        color={colors.foreground}
      />
      <Text variant="label">{label}</Text>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  toast: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'center',
    gap: spacing.xs,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.pill,
    paddingHorizontal: spacing.lg,
    paddingVertical: spacing.sm,
  },
  xpToast: {
    backgroundColor: colors.reward,
  },
  levelUpToast: {
    backgroundColor: colors.levelUp,
  },
});
