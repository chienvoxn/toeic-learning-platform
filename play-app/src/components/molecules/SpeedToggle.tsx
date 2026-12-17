import React from 'react';
import { Pressable, StyleSheet } from 'react-native';
import { Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing } from '@/theme';

export type PlaybackSpeed = 0.75 | 1 | 1.25;

export const PLAYBACK_SPEEDS: PlaybackSpeed[] = [0.75, 1, 1.25];

export function nextPlaybackSpeed(current: PlaybackSpeed): PlaybackSpeed {
  const idx = PLAYBACK_SPEEDS.indexOf(current);
  if (idx === -1) return 1;
  return PLAYBACK_SPEEDS[(idx + 1) % PLAYBACK_SPEEDS.length];
}

export interface SpeedToggleProps {
  speed: PlaybackSpeed;
  onChangeSpeed: (next: PlaybackSpeed) => void;
  disabled?: boolean;
}

export function SpeedToggle({ speed, onChangeSpeed, disabled = false }: SpeedToggleProps) {
  const label = `${speed}x`;
  return (
    <Pressable
      onPress={() => onChangeSpeed(nextPlaybackSpeed(speed))}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={`Tốc độ phát ${label}, chạm để đổi`}
      style={({ pressed }) => [
        styles.button,
        pressed && !disabled && styles.pressed,
        disabled && styles.disabled,
      ]}
    >
      <Text variant="label" style={styles.text}>
        {label}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  button: {
    minHeight: spacing.huge,
    minWidth: 54,
    paddingHorizontal: spacing.sm,
    borderRadius: radii.pill,
    borderWidth: borderWidths.base,
    borderBottomWidth: borderWidths.lipPressed,
    borderColor: colors.borderNeutral,
    borderBottomColor: colors.borderLipNeutral,
    backgroundColor: colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pressed: {
    backgroundColor: colors.subtle,
  },
  disabled: {
    opacity: 0.5,
  },
  text: {
    fontFamily: fontFamilies.mono,
    color: colors.brandSecondary,
  },
});
