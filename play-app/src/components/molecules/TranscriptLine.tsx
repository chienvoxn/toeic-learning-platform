import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { colors, radii, spacing } from '@/theme';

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
          style={{ color: active ? colors.primaryForeground : colors.mutedForeground }}
        >
          {timeLabel}
        </Text>
      </View>
      <Text
        variant="body"
        style={[
          styles.text,
          { color: active ? colors.foreground : colors.mutedForeground },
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
    paddingVertical: spacing.sm,
    paddingHorizontal: spacing.sm,
    borderRadius: radii.md,
    minHeight: 44,
  },
  activeRow: {
    backgroundColor: colors.accent,
    borderLeftWidth: 3,
    borderLeftColor: colors.primary,
  },
  timeBadge: {
    paddingHorizontal: spacing.xs,
    paddingVertical: spacing.xs,
    borderRadius: radii.sm,
    backgroundColor: colors.muted,
  },
  activeTimeBadge: {
    backgroundColor: colors.primary,
  },
  text: {
    flex: 1,
  },
});
