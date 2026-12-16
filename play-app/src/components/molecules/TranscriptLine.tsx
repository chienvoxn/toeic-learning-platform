import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing, typography } from '@/theme';

export interface TranscriptLineProps {
  startMs: number;
  text: string;
  active?: boolean;
  onPress?: (startMs: number) => void;
}

function formatTimeMs(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${String(seconds).padStart(2, '0')}`;
}

export function TranscriptLine({
  startMs,
  text,
  active = false,
  onPress,
}: TranscriptLineProps) {
  const timeLabel = formatTimeMs(startMs);
  return (
    <Pressable
      onPress={onPress ? () => onPress(startMs) : undefined}
      disabled={!onPress}
      accessibilityRole={onPress ? 'button' : 'text'}
      accessibilityLabel={`Mốc ${timeLabel}: ${text}`}
      accessibilityState={{ selected: active }}
      style={[styles.row, active && styles.activeRow]}
    >
      <View style={[styles.timeBadge, active && styles.activeTimeBadge]}>
        <Text
          variant="caption"
          style={[styles.timeText, { color: active ? colors.inkPrimary : colors.inkSecondary }]}
        >
          {timeLabel}
        </Text>
      </View>
      <Text
        variant="body"
        style={[
          styles.text,
          { color: active ? colors.inkPrimary : colors.inkSecondary },
        ]}
      >
        {text}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: spacing.sm,
    padding: spacing.md,
    borderRadius: radii.lg,
    borderWidth: borderWidths.thin,
    borderColor: colors.borderNeutral,
    backgroundColor: colors.surface,
    minHeight: spacing.huge,
  },
  activeRow: {
    backgroundColor: colors.accentRewardTint,
    borderColor: colors.accentReward,
    borderLeftWidth: 4,
    borderLeftColor: colors.accentReward,
  },
  timeBadge: {
    paddingHorizontal: spacing.xs,
    paddingVertical: spacing.xs,
    borderRadius: radii.sm,
    backgroundColor: colors.subtle,
  },
  activeTimeBadge: {
    backgroundColor: colors.surface,
  },
  timeText: {
    fontFamily: fontFamilies.mono,
    fontVariant: ['tabular-nums'],
  },
  text: {
    flex: 1,
    fontSize: typography.fontSize.transcript,
    lineHeight: typography.lineHeight.transcript,
  },
});
