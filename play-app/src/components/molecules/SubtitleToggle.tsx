import React from 'react';
import { Pressable, StyleSheet } from 'react-native';
import { Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing } from '@/theme';

export type SubtitleMode = 'EN' | 'EN+VI' | 'OFF';

export function nextSubtitleMode(current: SubtitleMode, hasVi: boolean): SubtitleMode {
  if (hasVi) {
    if (current === 'EN') return 'EN+VI';
    if (current === 'EN+VI') return 'OFF';
    return 'EN';
  }
  return current === 'EN' ? 'OFF' : 'EN';
}

export interface SubtitleToggleProps {
  mode: SubtitleMode;
  hasVi?: boolean;
  onChangeMode: (next: SubtitleMode) => void;
  disabled?: boolean;
}

export function SubtitleToggle({
  mode,
  hasVi = false,
  onChangeMode,
  disabled = false,
}: SubtitleToggleProps) {
  const label = mode === 'OFF' ? 'Phụ đề: Tắt' : `Phụ đề: ${mode}`;
  return (
    <Pressable
      onPress={() => onChangeMode(nextSubtitleMode(mode, hasVi))}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={`${label}, chạm để đổi`}
      accessibilityState={{ selected: mode !== 'OFF' }}
      style={({ pressed }) => [
        styles.button,
        mode !== 'OFF' && styles.active,
        pressed && !disabled && styles.pressed,
        disabled && styles.disabled,
      ]}
    >
      <Text
        variant="label"
        style={[styles.text, mode !== 'OFF' && styles.activeText]}
      >
        {mode === 'OFF' ? 'Tắt' : mode}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  button: {
    minHeight: 44,
    minWidth: 52,
    paddingHorizontal: spacing.sm,
    borderRadius: radii.button,
    borderWidth: borderWidths.thin,
    borderColor: colors.inkPrimary,
    backgroundColor: colors.surface,
    alignItems: 'center',
    justifyContent: 'center',
  },
  active: {
    backgroundColor: colors.accentHighlight,
  },
  pressed: {
    opacity: 0.85,
  },
  disabled: {
    opacity: 0.5,
  },
  text: {
    fontFamily: fontFamilies.mono,
    color: colors.inkPrimary,
  },
  activeText: {
    color: colors.inkPrimary,
  },
});
