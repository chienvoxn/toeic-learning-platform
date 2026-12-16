import React, { useEffect, useRef } from 'react';
import { Animated, Pressable, StyleSheet, View } from 'react-native';
import { Button } from '@/components/atoms';
import {
  FlashcardFace,
  RatingButtons,
  RatingOption,
  RatingValue,
} from '@/components/molecules';
import { motion, spacing } from '@/theme';

export interface FlashcardDeckProps {
  englishWord: string;
  ipa?: string;
  partOfSpeech?: string;
  vietnameseMeaning: string;
  exampleSentenceEn?: string;
  exampleSentenceVi?: string;
  toeicTip?: string;
  isFlipped: boolean;
  onFlip: () => void;
  ratingOptions: RatingOption[];
  onRate: (rating: RatingValue) => void;
  isSubmitting?: boolean;
  reduceMotion?: boolean;
}

export function FlashcardDeck({
  englishWord,
  ipa,
  partOfSpeech,
  vietnameseMeaning,
  exampleSentenceEn,
  exampleSentenceVi,
  toeicTip,
  isFlipped,
  onFlip,
  ratingOptions,
  onRate,
  isSubmitting = false,
  reduceMotion = false,
}: FlashcardDeckProps) {
  const flipAnim = useRef(new Animated.Value(isFlipped ? 1 : 0)).current;

  useEffect(() => {
    if (reduceMotion) {
      flipAnim.setValue(isFlipped ? 1 : 0);
      return;
    }
    Animated.timing(flipAnim, {
      toValue: isFlipped ? 1 : 0,
      duration: motion.flipMs,
      useNativeDriver: false,
    }).start();
  }, [isFlipped, reduceMotion, flipAnim]);

  const scaleX = flipAnim.interpolate({
    inputRange: [0, 0.5, 1],
    outputRange: [1, 0.94, 1],
  });

  return (
    <View style={styles.container}>
      <Pressable
        onPress={onFlip}
        accessibilityRole="button"
        accessibilityLabel={
          isFlipped ? 'Lật về mặt trước thẻ' : 'Lật xem nghĩa thẻ'
        }
      >
        <Animated.View style={reduceMotion ? undefined : { transform: [{ scaleX }] }}>
          <FlashcardFace
            side={isFlipped ? 'back' : 'front'}
            englishWord={englishWord}
            ipa={ipa}
            partOfSpeech={partOfSpeech}
            vietnameseMeaning={vietnameseMeaning}
            exampleSentenceEn={exampleSentenceEn}
            exampleSentenceVi={exampleSentenceVi}
            toeicTip={toeicTip}
          />
        </Animated.View>
      </Pressable>

      {!isFlipped ? (
        <Button
          label="Hiện đáp án"
          onPress={onFlip}
          variant="primary"
          accessibilityLabel="Hiện đáp án"
        />
      ) : (
        <RatingButtons
          options={ratingOptions}
          onRate={onRate}
          disabled={isSubmitting}
        />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.lg,
  },
});
