import React from 'react';
import { StyleSheet, View } from 'react-native';
import { AudioButton, LipSurface, Text } from '@/components/atoms';
import { colors, radii, spacing, typography } from '@/theme';

export interface FlashcardFaceProps {
  side: 'front' | 'back';
  englishWord: string;
  ipa?: string;
  partOfSpeech?: string;
  vietnameseMeaning: string;
  exampleSentenceEn?: string;
  exampleSentenceVi?: string;
  toeicTip?: string;
}

function renderHighlightedExample(sentence: string, targetWord: string) {
  if (!targetWord.trim()) {
    return <Text variant="body">{sentence}</Text>;
  }
  const escaped = targetWord.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const regex = new RegExp(`(${escaped})`, 'gi');
  const parts = sentence.split(regex);

  return (
    <Text variant="body">
      {parts.map((part, idx) =>
        part.toLowerCase() === targetWord.toLowerCase() ? (
          <Text key={idx} variant="bodyBold" style={styles.boldTarget}>
            {part}
          </Text>
        ) : (
          part
        ),
      )}
    </Text>
  );
}

export function FlashcardFace({
  side,
  englishWord,
  ipa,
  partOfSpeech,
  vietnameseMeaning,
  exampleSentenceEn,
  exampleSentenceVi,
}: FlashcardFaceProps) {
  if (side === 'front') {
    return (
      <LipSurface radius={radii.card} style={[styles.card, styles.frontCard]}>
        <View
          style={styles.frontCenter}
          accessibilityLabel={`Mặt trước thẻ: ${englishWord}`}
        >
          <Text variant="display" style={styles.wordText}>
            {englishWord}
          </Text>
          {ipa ? (
            <View style={styles.ipaPill}>
              <Text variant="mono" tone="muted" style={styles.ipaText}>
                {ipa}
              </Text>
            </View>
          ) : null}
          <View style={styles.audioCenter}>
            <AudioButton text={englishWord} testID="flashcard-front-audio" />
          </View>
        </View>
        <Text variant="caption" tone="muted" style={styles.flipHint}>
          Chạm để xem nghĩa
        </Text>
      </LipSurface>
    );
  }

  return (
    <LipSurface radius={radii.card} style={[styles.card, styles.backCard]}>
      <View
        style={styles.backContent}
        accessibilityLabel={`Mặt sau thẻ: ${vietnameseMeaning}`}
      >
        <View style={styles.backHeader}>
          <View style={styles.backWordRow}>
            <View style={styles.backWordGroup}>
              <Text variant="h2">{englishWord}</Text>
              {ipa ? (
                <Text variant="mono" tone="muted">
                  {ipa}
                </Text>
              ) : null}
            </View>
            <AudioButton text={englishWord} size="sm" testID="flashcard-back-audio" />
          </View>
          {partOfSpeech ? (
            <View style={styles.posPill}>
              <Text variant="caption" style={styles.posText}>
                {partOfSpeech}
              </Text>
            </View>
          ) : null}
        </View>

        <Text variant="h2" style={styles.meaningText}>
          {vietnameseMeaning}
        </Text>

        {exampleSentenceEn ? (
          <View style={styles.exampleBox}>
            {renderHighlightedExample(exampleSentenceEn, englishWord)}
            {exampleSentenceVi ? (
              <Text variant="caption" tone="muted">
                {exampleSentenceVi}
              </Text>
            ) : null}
          </View>
        ) : null}
      </View>
    </LipSurface>
  );
}

const styles = StyleSheet.create({
  card: {
    padding: spacing.xxl,
    minHeight: 340,
  },
  frontCard: {
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  backCard: {
    justifyContent: 'flex-start',
  },
  frontCenter: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.md,
  },
  wordText: {
    fontSize: typography.fontSize.flashcardWord,
    fontFamily: typography.fontFamily.display,
    fontWeight: typography.fontWeight.extrabold,
    textAlign: 'center',
    color: colors.inkPrimary,
  },
  ipaPill: {
    backgroundColor: colors.subtle,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.xs,
    borderRadius: radii.pill,
  },
  ipaText: {
    fontSize: typography.fontSize.body,
  },
  audioCenter: {
    marginTop: spacing.sm,
  },
  flipHint: {
    textAlign: 'center',
    marginTop: spacing.md,
  },
  backContent: {
    gap: spacing.lg,
  },
  backHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    gap: spacing.md,
  },
  backWordRow: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
  },
  backWordGroup: {
    flex: 1,
    gap: spacing.xs,
  },
  posPill: {
    backgroundColor: colors.accentBonusTint,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.xs,
    borderRadius: radii.pill,
  },
  posText: {
    color: colors.accentBonusLip,
    fontFamily: typography.fontFamily.heading,
    fontWeight: typography.fontWeight.bold,
  },
  meaningText: {
    color: colors.inkPrimary,
    fontSize: typography.fontSize.h2,
    fontFamily: typography.fontFamily.heading,
    fontWeight: typography.fontWeight.bold,
  },
  exampleBox: {
    backgroundColor: colors.canvas,
    borderRadius: radii.button,
    padding: spacing.lg,
    gap: spacing.xs,
  },
  boldTarget: {
    color: colors.brandSecondary,
    fontWeight: typography.fontWeight.bold,
  },
});
