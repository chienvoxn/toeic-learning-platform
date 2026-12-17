import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet, View } from 'react-native';
import { AudioButton, LipButton, Spinner, Text } from '@/components/atoms';
import { borderWidths, colors, fontFamilies, radii, spacing, typography } from '@/theme';

export interface WordLookupCardData {
  cardId: string;
  englishWord: string;
  ipa: string | null;
  partOfSpeech: string | null;
  vietnameseMeaning: string;
  exampleSentenceEn: string | null;
  exampleSentenceVi: string | null;
  toeicTip: string | null;
  saved: boolean;
}

export interface WordLookupSheetBodyProps {
  word: string;
  isLoading: boolean;
  isNotFound: boolean;
  errorMessage: string | null;
  canRetry: boolean;
  onRetry?: () => void;
  card: WordLookupCardData | null;
  isSaving: boolean;
  saveError: string | null;
  onSave?: () => void;
  reduceMotion?: boolean;
}

export function WordLookupSheetBody({
  word,
  isLoading,
  isNotFound,
  errorMessage,
  canRetry,
  onRetry,
  card,
  isSaving,
  saveError,
  onSave,
  reduceMotion = false,
}: WordLookupSheetBodyProps) {
  const scaleAnim = useRef(new Animated.Value(1)).current;
  const prevSavedRef = useRef<boolean>(Boolean(card?.saved));

  useEffect(() => {
    const isNowSaved = Boolean(card?.saved);
    if (isNowSaved && !prevSavedRef.current && !reduceMotion) {
      Animated.sequence([
        Animated.timing(scaleAnim, {
          toValue: 1.04,
          duration: 110,
          useNativeDriver: true,
        }),
        Animated.timing(scaleAnim, {
          toValue: 1,
          duration: 120,
          useNativeDriver: true,
        }),
      ]).start();
    }
    prevSavedRef.current = isNowSaved;
  }, [card?.saved, reduceMotion, scaleAnim]);

  if (isLoading) {
    return (
      <View style={styles.stateBox}>
        <Spinner size="small" />
        <Text variant="body" style={styles.stateText}>
          Đang tra...
        </Text>
      </View>
    );
  }

  if (isNotFound) {
    return (
      <View style={styles.stateBox}>
        <Text variant="h2" style={styles.wordTitle}>
          {word}
        </Text>
        <Text variant="body" style={styles.stateText}>
          Chưa có từ này trong kho từ của ứng dụng
        </Text>
      </View>
    );
  }

  if (errorMessage) {
    return (
      <View style={styles.stateBox}>
        <Text variant="body" style={styles.errorText}>
          {errorMessage}
        </Text>
        {canRetry && onRetry ? (
          <LipButton onPress={onRetry}>
            <Text variant="label">THỬ LẠI</Text>
          </LipButton>
        ) : null}
      </View>
    );
  }

  if (!card) {
    return null;
  }

  const saveLabel = card.saved
    ? 'ĐÃ LƯU ✓'
    : isSaving
      ? 'ĐANG LƯU...'
      : 'LƯU VÀO FLASHCARD';

  return (
    <View style={styles.container}>
      <View style={styles.topRow}>
        <Text variant="h2" style={styles.wordTitle}>
          {card.englishWord}
        </Text>
        <AudioButton text={card.englishWord} size="sm" />
        {card.partOfSpeech ? (
          <View style={styles.posPill}>
            <Text variant="caption" style={styles.posText}>
              {card.partOfSpeech}
            </Text>
          </View>
        ) : null}
        {card.ipa ? (
          <View style={styles.ipaPill}>
            <Text variant="caption" style={styles.ipaText}>
              {card.ipa}
            </Text>
          </View>
        ) : null}
      </View>

      <Text variant="body" style={styles.meaning}>
        {card.vietnameseMeaning}
      </Text>

      {card.exampleSentenceEn || card.exampleSentenceVi ? (
        <View style={styles.exampleBox}>
          {card.exampleSentenceEn ? (
            <Text variant="body" style={styles.exampleEn}>
              {card.exampleSentenceEn}
            </Text>
          ) : null}
          {card.exampleSentenceVi ? (
            <Text variant="caption" style={styles.exampleVi}>
              {card.exampleSentenceVi}
            </Text>
          ) : null}
        </View>
      ) : null}

      {card.toeicTip ? (
        <View style={styles.tipBox}>
          <Text variant="caption" style={styles.tipLabel}>
            Mẹo TOEIC: {card.toeicTip}
          </Text>
        </View>
      ) : null}

      {saveError ? (
        <Text variant="caption" style={styles.errorText}>
          {saveError}
        </Text>
      ) : null}

      <Animated.View style={{ transform: [{ scale: scaleAnim }] }}>
        <LipButton
          style={{ width: '100%' }}
          disabled={card.saved || isSaving}
          onPress={onSave}
          accessibilityLabel={saveLabel}
        >
          <Text
            variant="label"
            style={{
              color: card.saved || isSaving ? colors.inkPrimary : colors.surface,
            }}
          >
            {saveLabel}
          </Text>
        </LipButton>
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.md,
  },
  stateBox: {
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: spacing.lg,
    gap: spacing.sm,
  },
  stateText: {
    color: colors.inkSecondary,
    textAlign: 'center',
  },
  errorText: {
    color: colors.accentDangerLip,
    textAlign: 'center',
  },
  topRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: spacing.sm,
  },
  wordTitle: {
    fontFamily: fontFamilies.display,
    fontSize: typography.fontSize.h2,
    color: colors.inkPrimary,
  },
  posPill: {
    backgroundColor: colors.accentBonusTint,
    paddingHorizontal: spacing.sm,
    paddingVertical: spacing.xs,
    borderRadius: radii.pill,
  },
  posText: {
    color: colors.accentBonusLip,
    fontWeight: '700',
  },
  ipaPill: {
    backgroundColor: colors.subtle,
    paddingHorizontal: spacing.sm,
    paddingVertical: spacing.xs,
    borderRadius: radii.sm,
  },
  ipaText: {
    fontFamily: fontFamilies.mono,
    color: colors.inkPrimary,
  },
  meaning: {
    fontWeight: '700',
    color: colors.inkPrimary,
    fontSize: typography.fontSize.md,
  },
  exampleBox: {
    backgroundColor: colors.canvas,
    borderRadius: radii.lg,
    padding: spacing.md,
    gap: spacing.xs,
    borderWidth: borderWidths.thin,
    borderColor: colors.borderNeutral,
  },
  exampleEn: {
    color: colors.inkPrimary,
  },
  exampleVi: {
    color: colors.inkSecondary,
  },
  tipBox: {
    backgroundColor: colors.accentRewardTint,
    borderRadius: radii.md,
    paddingHorizontal: spacing.sm,
    paddingVertical: spacing.xs,
  },
  tipLabel: {
    color: colors.inkPrimary,
  },
});
