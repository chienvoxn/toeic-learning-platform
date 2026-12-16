import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, HardShadow, Text } from '@/components/atoms';
import { borderWidths, colors, radii, spacing, typography } from '@/theme';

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
      <HardShadow offset={4} borderRadius={radii.card}>
        <View
          style={[styles.card, styles.frontCard]}
          accessibilityLabel={`Mặt trước thẻ: ${englishWord}`}
        >
          <View style={styles.frontCenter}>
            <Text variant="display" style={styles.wordText}>
              {englishWord}
            </Text>
            {ipa ? (
              <Text variant="mono" tone="muted" style={styles.ipaText}>
                {ipa}
              </Text>
            ) : null}
          </View>
        </View>
      </HardShadow>
    );
  }

  return (
    <HardShadow offset={4} borderRadius={radii.card}>
      <View
        style={[styles.card, styles.backCard]}
        accessibilityLabel={`Mặt sau thẻ: ${vietnameseMeaning}`}
      >
        <View style={styles.backHeader}>
          <View style={styles.backWordGroup}>
            <Text variant="h2">{englishWord}</Text>
            {ipa ? (
              <Text variant="mono" tone="muted">
                {ipa}
              </Text>
            ) : null}
          </View>
          {partOfSpeech ? <Badge label={partOfSpeech} /> : null}
        </View>

        <Text variant="h3" style={styles.meaningText}>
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
    </HardShadow>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.surface,
    borderWidth: borderWidths.base,
    borderColor: colors.inkPrimary,
    borderRadius: radii.card,
    padding: spacing.xxl,
    minHeight: 320,
    gap: spacing.lg,
  },
  frontCard: {
    justifyContent: 'center',
    alignItems: 'center',
  },
  backCard: {
    justifyContent: 'flex-start',
  },
  frontCenter: {
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.sm,
  },
  wordText: {
    textAlign: 'center',
  },
  ipaText: {
    fontSize: typography.fontSize.body,
    lineHeight: typography.lineHeight.body,
  },
  backHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: spacing.sm,
    borderBottomWidth: borderWidths.thin,
    borderBottomColor: colors.subtle,
    paddingBottom: spacing.md,
  },
  backWordGroup: {
    flex: 1,
    gap: spacing.xs,
  },
  meaningText: {
    color: colors.inkPrimary,
  },
  exampleBox: {
    backgroundColor: colors.subtle,
    borderRadius: radii.button,
    padding: spacing.md,
    gap: spacing.xs,
  },
  boldTarget: {
    color: colors.inkPrimary,
    fontWeight: '700',
  },
});
