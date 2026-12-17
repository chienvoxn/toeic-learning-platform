import React from 'react';
import { Platform, Pressable, StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing, typography } from '@/theme';

export interface TranscriptToken {
  text: string;
  isWord: boolean;
}

const WORD_TOKEN_REGEX = /[A-Za-z]+(?:['’-][A-Za-z]+)*/g;

export function tokenizeTranscriptText(text: string): TranscriptToken[] {
  const tokens: TranscriptToken[] = [];
  let lastIndex = 0;
  const regex = new RegExp(WORD_TOKEN_REGEX.source, 'g');
  let match: RegExpExecArray | null;

  while ((match = regex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      tokens.push({
        text: text.slice(lastIndex, match.index),
        isWord: false,
      });
    }
    tokens.push({
      text: match[0],
      isWord: true,
    });
    lastIndex = match.index + match[0].length;
  }

  if (lastIndex < text.length) {
    tokens.push({
      text: text.slice(lastIndex),
      isWord: false,
    });
  }

  return tokens;
}

export interface TranscriptLineProps {
  startMs: number;
  text: string;
  translation?: string;
  active?: boolean;
  onPress?: (startMs: number) => void;
  onWordPress?: (word: string) => void;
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
  translation,
  active = false,
  onPress,
  onWordPress,
}: TranscriptLineProps) {
  const timeLabel = formatTimeMs(startMs);
  const tokens = onWordPress ? tokenizeTranscriptText(text) : null;
  const textColor = active ? colors.inkPrimary : colors.inkSecondary;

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
          style={[styles.timeText, { color: textColor }]}
        >
          {timeLabel}
        </Text>
      </View>
      <View style={styles.contentColumn}>
        {tokens ? (
          <View style={styles.tokenFlow}>
            {tokens.map((token, idx) =>
              token.isWord ? (
                <Pressable
                  key={`w-${idx}-${token.text}`}
                  onPress={(e) => {
                    e?.stopPropagation?.();
                    onWordPress?.(token.text);
                  }}
                  hitSlop={{ top: 10, bottom: 10, left: 2, right: 2 }}
                  accessibilityRole="button"
                  accessibilityLabel={`Tra từ: ${token.text}`}
                  style={({ pressed }) => [
                    styles.wordButton,
                    pressed && styles.wordButtonPressed,
                  ]}
                >
                  <Text variant="body" style={[styles.text, { color: textColor }]}>
                    {token.text}
                  </Text>
                </Pressable>
              ) : (
                <Text
                  key={`t-${idx}`}
                  variant="body"
                  style={[styles.text, { color: textColor }]}
                >
                  {token.text}
                </Text>
              )
            )}
          </View>
        ) : (
          <Text variant="body" style={[styles.text, { color: textColor }]}>
            {text}
          </Text>
        )}
        {translation ? (
          <Text variant="caption" style={styles.translationText}>
            {translation}
          </Text>
        ) : null}
      </View>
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
  contentColumn: {
    flex: 1,
    gap: spacing.xs,
  },
  tokenFlow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'baseline',
  },
  wordButton: {
    borderBottomWidth: 1,
    borderStyle: 'dotted',
    borderBottomColor: colors.dottedUnderline,
    ...(Platform.OS === 'web' ? ({ cursor: 'pointer' } as object) : {}),
  },
  wordButtonPressed: {
    backgroundColor: colors.accentRewardTint,
    borderRadius: radii.sm,
  },
  text: {
    fontSize: typography.fontSize.transcript,
    lineHeight: typography.lineHeight.transcript,
  },
  translationText: {
    color: colors.inkSecondary,
  },
});
