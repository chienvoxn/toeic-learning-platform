import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Icon, Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing } from '@/theme';
import { PlaybackSpeed, SpeedToggle } from './SpeedToggle';
import { SubtitleMode, SubtitleToggle } from './SubtitleToggle';

export interface PlaybackControlsProps {
  isPlaying: boolean;
  onTogglePlay: () => void;
  onSeekBy?: (deltaMs: number) => void;
  speed?: PlaybackSpeed;
  onChangeSpeed?: (next: PlaybackSpeed) => void;
  supportsSeekAndSpeed?: boolean;
  hasTranscript?: boolean;
  hasViTranscript?: boolean;
  subtitleMode?: SubtitleMode;
  onChangeSubtitleMode?: (next: SubtitleMode) => void;
  disabled?: boolean;
}

export function PlaybackControls({
  isPlaying,
  onTogglePlay,
  onSeekBy,
  speed = 1,
  onChangeSpeed,
  supportsSeekAndSpeed = true,
  hasTranscript = false,
  hasViTranscript = false,
  subtitleMode = 'EN',
  onChangeSubtitleMode,
  disabled = false,
}: PlaybackControlsProps) {
  return (
    <View style={styles.bar} accessibilityLabel="Điều khiển phát video">
      <View style={styles.leftGroup}>
        {supportsSeekAndSpeed && onSeekBy ? (
          <Pressable
            onPress={() => onSeekBy(-5000)}
            disabled={disabled}
            accessibilityRole="button"
            accessibilityLabel="Tua lùi 5 giây"
            style={({ pressed }) => [styles.iconBtn, pressed && !disabled && styles.pressed]}
          >
            <Text variant="label" style={styles.monoText}>
              -5s
            </Text>
          </Pressable>
        ) : null}

        <Pressable
          onPress={onTogglePlay}
          disabled={disabled}
          accessibilityRole="button"
          accessibilityLabel={isPlaying ? 'Tạm dừng' : 'Phát'}
          style={({ pressed }) => [styles.playBtn, pressed && !disabled && styles.pressed]}
        >
          <Icon
            name={isPlaying ? 'pause' : 'play'}
            size={18}
            color={colors.primaryForeground}
          />
          <Text variant="label" style={styles.playText}>
            {isPlaying ? 'Tạm dừng' : 'Phát'}
          </Text>
        </Pressable>

        {supportsSeekAndSpeed && onSeekBy ? (
          <Pressable
            onPress={() => onSeekBy(5000)}
            disabled={disabled}
            accessibilityRole="button"
            accessibilityLabel="Tua tới 5 giây"
            style={({ pressed }) => [styles.iconBtn, pressed && !disabled && styles.pressed]}
          >
            <Text variant="label" style={styles.monoText}>
              +5s
            </Text>
          </Pressable>
        ) : null}
      </View>

      <View style={styles.rightGroup}>
        {supportsSeekAndSpeed && onChangeSpeed ? (
          <SpeedToggle speed={speed} onChangeSpeed={onChangeSpeed} disabled={disabled} />
        ) : null}

        {hasTranscript && onChangeSubtitleMode ? (
          <SubtitleToggle
            mode={subtitleMode}
            hasVi={hasViTranscript}
            onChangeMode={onChangeSubtitleMode}
            disabled={disabled}
          />
        ) : null}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  bar: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: spacing.sm,
    paddingVertical: spacing.sm,
    paddingHorizontal: spacing.sm,
    backgroundColor: colors.subtle,
    borderRadius: radii.card,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
  },
  leftGroup: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
  },
  rightGroup: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
  },
  iconBtn: {
    minHeight: 44,
    minWidth: 48,
    paddingHorizontal: spacing.sm,
    borderRadius: radii.button,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    backgroundColor: colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  playBtn: {
    minHeight: 44,
    paddingHorizontal: spacing.md,
    borderRadius: radii.button,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    backgroundColor: colors.accentPrimary,
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
  },
  playText: {
    color: colors.primaryForeground,
  },
  monoText: {
    fontFamily: fontFamilies.mono,
    color: colors.inkPrimary,
  },
  pressed: {
    opacity: 0.85,
  },
});
