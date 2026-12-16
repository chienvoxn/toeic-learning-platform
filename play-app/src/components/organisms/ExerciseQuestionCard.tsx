import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Text } from '@/components/atoms';
import { AnswerOption } from '@/components/molecules';
import { colors, radii, spacing } from '@/theme';

export interface ExerciseQuestionCardProps {
  position: number;
  totalQuestions: number;
  prompt: string;
  options: {
    A: string;
    B: string;
    C: string;
    D?: string;
  };
  selectedChoice: 'A' | 'B' | 'C' | 'D' | null;
  disabled?: boolean;
  onSelectChoice: (choice: 'A' | 'B' | 'C' | 'D') => void;
}

const CHOICES: ('A' | 'B' | 'C' | 'D')[] = ['A', 'B', 'C', 'D'];

export function ExerciseQuestionCard({
  position,
  totalQuestions,
  prompt,
  options,
  selectedChoice,
  disabled = false,
  onSelectChoice,
}: ExerciseQuestionCardProps) {
  return (
    <View style={styles.card}>
      <Text variant="caption" style={{ color: colors.mutedForeground }}>
        Câu {position}/{totalQuestions}
      </Text>
      <Text variant="h3">{prompt}</Text>
      <View style={styles.options}>
        {CHOICES.map((choice) => {
          const text = options[choice];
          if (!text) return null;
          return (
            <AnswerOption
              key={choice}
              choice={choice}
              text={text}
              state={selectedChoice === choice ? 'selected' : 'default'}
              disabled={disabled}
              onSelect={onSelectChoice}
            />
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.card,
    borderRadius: radii.lg,
    borderWidth: 1,
    borderColor: colors.border,
    padding: spacing.md,
    gap: spacing.sm,
  },
  options: {
    gap: spacing.xs,
    marginTop: spacing.xs,
  },
});
