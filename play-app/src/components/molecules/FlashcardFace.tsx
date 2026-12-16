import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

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

export function FlashcardFace({
  side,
  englishWord,
  ipa,
  partOfSpeech,
  vietnameseMeaning,
  exampleSentenceEn,
  exampleSentenceVi,
  toeicTip,
}: FlashcardFaceProps) {
  if (side === 'front') {
    return (
      <View
        style={[styles.card, shadows.brutal]}
        accessibilityLabel={`Mặt trước thẻ: ${englishWord}`}
      >
        <View style={styles.frontHeader}>
          {partOfSpeech ? <Badge label={partOfSpeech} tone="levelUp" /> : null}
          <Text variant="caption" tone="muted">
            Chạm để lật thẻ
          </Text>
        </View>
        <View style={styles.frontCenter}>
          <Text variant="display" style={styles.wordText}>
            {englishWord}
          </Text>
          {ipa ? (
            <Text variant="h3" tone="muted">
              {ipa}
            </Text>
          ) : null}
        </View>
      </View>
    );
  }

  return (
    <View
      style={[styles.card, styles.backCard, shadows.brutal]}
      accessibilityLabel={`Mặt sau thẻ: ${vietnameseMeaning}`}
    >
      <View style={styles.backHeader}>
        <Text variant="h3">{englishWord}</Text>
        {partOfSpeech ? <Badge label={partOfSpeech} tone="levelUp" /> : null}
      </View>

      <Text variant="h1" style={styles.meaningText}>
        {vietnameseMeaning}
      </Text>

      {exampleSentenceEn ? (
        <View style={styles.exampleBox}>
          <Text variant="label">{exampleSentenceEn}</Text>
          {exampleSentenceVi ? (
            <Text variant="body" tone="muted">
              {exampleSentenceVi}
            </Text>
          ) : null}
        </View>
      ) : null}

      {toeicTip ? (
        <View style={styles.tipBox}>
          <Text variant="caption" tone="default">
            Mẹo TOEIC: {toeicTip}
          </Text>
        </View>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xxl,
    padding: spacing.xl,
    minHeight: 260,
    justifyContent: 'space-between',
    gap: spacing.md,
  },
  backCard: {
    backgroundColor: colors.background,
  },
  frontHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  frontCenter: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
    gap: spacing.sm,
  },
  wordText: {
    textAlign: 'center',
  },
  backHeader: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: spacing.sm,
  },
  meaningText: {
    color: colors.foreground,
  },
  exampleBox: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.thin,
    borderColor: colors.borderSubtle,
    borderRadius: radii.lg,
    padding: spacing.md,
    gap: spacing.xs,
  },
  tipBox: {
    backgroundColor: colors.primaryLight,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    borderRadius: radii.md,
    padding: spacing.sm,
  },
});
