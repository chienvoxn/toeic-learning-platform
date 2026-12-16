import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet, View } from 'react-native';
import { Badge, Icon, Text } from '@/components/atoms';
import { colors, radii, shadows, spacing } from '@/theme';

export interface ScoreSummaryProps {
  correctCount: number;
  totalQuestions: number;
  scorePercent: number;
  reduceMotion?: boolean;
}

export function ScoreSummary({
  correctCount,
  totalQuestions,
  scorePercent,
  reduceMotion = false,
}: ScoreSummaryProps) {
  const scale = useRef(new Animated.Value(reduceMotion ? 1 : 0.92)).current;

  useEffect(() => {
    if (reduceMotion) {
      scale.setValue(1);
      return;
    }
    Animated.spring(scale, {
      toValue: 1,
      useNativeDriver: true,
      friction: 6,
    }).start();
  }, [reduceMotion, scale]);

  const passed = scorePercent >= 80;

  return (
    <Animated.View
      style={[styles.card, { transform: [{ scale }] }]}
      accessibilityRole="summary"
      accessibilityLabel={`Kết quả: ${correctCount} trên ${totalQuestions} câu đúng, đạt ${scorePercent}%`}
    >
      <View style={styles.row}>
        <Icon
          name={passed ? 'trophy' : 'checkmark-done-circle'}
          size={28}
          color={passed ? colors.reward : colors.primary}
        />
        <View style={styles.textWrap}>
          <Text variant="h2">{scorePercent}%</Text>
          <Text variant="caption" style={{ color: colors.mutedForeground }}>
            Đúng {correctCount}/{totalQuestions} câu (máy chủ chấm)
          </Text>
        </View>
        <Badge
          label={passed ? 'Xuất sắc' : 'Hoàn thành'}
          tone={passed ? 'reward' : 'success'}
        />
      </View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.card,
    borderRadius: radii.lg,
    borderWidth: 1,
    borderColor: colors.border,
    padding: spacing.md,
    ...shadows.subtle,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
  },
  textWrap: {
    flex: 1,
    gap: spacing.xs,
  },
});
