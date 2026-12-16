import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet, View } from 'react-native';
import { Badge, ProgressBar, Text } from '@/components/atoms';
import { useReduceMotion } from '@/lib/reduceMotion';
import { borderWidths, colors, motion, radii, shadows, spacing } from '@/theme';

export interface DailyGoalRingProps {
  todayXp: number;
  dailyGoalXp: number;
  completed?: boolean;
}

export function DailyGoalRing({
  todayXp,
  dailyGoalXp,
  completed = false,
}: DailyGoalRingProps) {
  const reduceMotion = useReduceMotion();
  const scaleAnim = useRef(new Animated.Value(1)).current;
  const safeGoal = dailyGoalXp > 0 ? dailyGoalXp : 50;
  const percent = Math.min(100, Math.round((todayXp / safeGoal) * 100));
  const isDone = completed || todayXp >= safeGoal;

  useEffect(() => {
    if (!isDone || reduceMotion) {
      scaleAnim.setValue(1);
      return;
    }

    Animated.sequence([
      Animated.timing(scaleAnim, {
        toValue: 1.03,
        duration: motion.fastMs,
        useNativeDriver: true,
      }),
      Animated.timing(scaleAnim, {
        toValue: 1,
        duration: motion.fastMs,
        useNativeDriver: true,
      }),
    ]).start();
  }, [isDone, reduceMotion, scaleAnim]);

  return (
    <Animated.View
      accessible
      accessibilityLabel={`Mục tiêu ngày: ${todayXp} trên ${safeGoal} XP (${percent}%)`}
      style={[
        styles.card,
        shadows.brutal,
        isDone ? styles.completedCard : null,
        { transform: [{ scale: scaleAnim }] },
      ]}
    >
      <View style={styles.header}>
        <Text variant="h3">Mục tiêu hôm nay</Text>
        <Badge
          label={isDone ? 'Hoàn thành' : `${percent}%`}
          tone={isDone ? 'success' : 'primary'}
        />
      </View>

      <View style={styles.valueRow}>
        <Text variant="display">{todayXp}</Text>
        <Text variant="body" tone="muted">
          / {safeGoal} XP
        </Text>
      </View>

      <ProgressBar
        value={todayXp}
        max={safeGoal}
        fillColor={isDone ? colors.streakStrong : colors.progressFill}
        accessibilityLabel={`Tiến độ mục tiêu ngày ${percent}%`}
      />
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.lg,
    gap: spacing.md,
  },
  completedCard: {
    backgroundColor: colors.reward,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: spacing.sm,
  },
  valueRow: {
    flexDirection: 'row',
    alignItems: 'baseline',
    gap: spacing.xs,
  },
});
