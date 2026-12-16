import React, { useMemo } from 'react';
import { Platform, StyleSheet, ViewStyle, StyleProp } from 'react-native';
import * as Speech from 'expo-speech';
import { colors, radii, spacing } from '@/theme';
import { LipButton } from './LipButton';
import { Icon } from './Icon';

export interface AudioButtonProps {
  text: string;
  language?: string;
  size?: 'md' | 'sm';
  disabled?: boolean;
  accessibilityLabel?: string;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

export function isTtsSupported(): boolean {
  if (Platform.OS === 'web') {
    return typeof window !== 'undefined' && 'speechSynthesis' in window;
  }
  return typeof Speech?.speak === 'function';
}

/**
 * DS2 Circular Audio Button (brandSecondary fill, brandSecondaryLip 4px bottom lip).
 * Speaks the given word via expo-speech (en-US) without network calls.
 */
export function AudioButton({
  text,
  language = 'en-US',
  size = 'md',
  disabled = false,
  accessibilityLabel,
  style,
  testID,
}: AudioButtonProps) {
  const supported = useMemo(() => isTtsSupported(), []);
  const isDisabled = disabled || !supported || !text.trim();
  const dimension = spacing.huge; // Always 48x48px circular touch target

  const handlePress = () => {
    if (isDisabled) return;
    try {
      Speech.stop();
      Speech.speak(text, { language });
    } catch {
      // Friendly no-op if platform TTS throws
    }
  };

  return (
    <LipButton
      testID={testID}
      onPress={handlePress}
      disabled={isDisabled}
      fillColor={colors.brandSecondary}
      lipColor={colors.brandSecondaryLip}
      radius={radii.pill}
      minHeight={dimension}
      accessibilityLabel={accessibilityLabel ?? `Phát âm từ ${text}`}
      accessibilityHint={supported ? 'Nhấn để nghe phát âm tiếng Anh' : 'Thiết bị không hỗ trợ phát âm'}
      style={[
        styles.circle,
        {
          width: dimension,
          height: dimension,
        },
        style,
      ]}
    >
      <Icon
        name="volume-high"
        size={size === 'sm' ? 20 : 22}
        color={isDisabled ? colors.inkSecondary : colors.primaryForeground}
      />
    </LipButton>
  );
}

const styles = StyleSheet.create({
  circle: {
    paddingHorizontal: spacing.none,
    paddingVertical: spacing.none,
  },
});
