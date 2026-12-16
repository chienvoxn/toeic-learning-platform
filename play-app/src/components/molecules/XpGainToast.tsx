import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { colors, spacing } from '@/theme';

export interface XpGainToastProps {
  xpDelta: number;
  leveledUpTo?: number | null;
  reduceMotion?: boolean;
  onDismiss?: () => void;
}

/**
 * Static inline XP gain indicator (replaces floating toast/level-up popup per DS-decisions).
 * Only renders when server reports a positive XP delta.
 */
export function XpGainToast({ xpDelta }: XpGainToastProps) {
  if (xpDelta <= 0) {
    return null;
  }

  return (
    <View
      style={styles.container}
      accessibilityLiveRegion="polite"
      accessibilityLabel={`+${xpDelta} XP`}
      testID="xp-gain-static"
    >
      <Text variant="mono" style={styles.text}>
        +{xpDelta} XP
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    alignSelf: 'center',
    paddingVertical: spacing.xs,
    paddingHorizontal: spacing.sm,
  },
  text: {
    color: colors.accentPrimary,
    fontWeight: '700',
  },
});
