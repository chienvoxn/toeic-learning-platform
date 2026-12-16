import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Badge, LipButton, LipSurface, Text } from '@/components/atoms';
import { AnswerOption, ScoreSummary } from '@/components/molecules';
import { colors, radii, spacing } from '@/theme';

export interface GradedQuestionView {
  position: number;
  prompt: string;
  options: {
    A: string;
    B: string;
    C: string;
    D?: string;
  };
  chosen: 'A' | 'B' | 'C' | 'D' | null;
  correctChoice: 'A' | 'B' | 'C' | 'D';
  isCorrect: boolean;
  explanation: string | null;
}

export interface ExerciseResultPanelProps {
  correctCount: number;
  totalQuestions: number;
  scorePercent: number;
  questions: GradedQuestionView[];
  reduceMotion?: boolean;
  onRetry: () => void;
  onBackToLibrary: () => void;
}

const CHOICES: ('A' | 'B' | 'C' | 'D')[] = ['A', 'B', 'C', 'D'];

export function ExerciseResultPanel({
  correctCount,
  totalQuestions,
  scorePercent,
  questions,
  reduceMotion = false,
  onRetry,
  onBackToLibrary,
}: ExerciseResultPanelProps) {
  return (
    <View style={styles.container}>
      <ScoreSummary
        correctCount={correctCount}
        totalQuestions={totalQuestions}
        scorePercent={scorePercent}
        reduceMotion={reduceMotion}
      />

      {questions.map((q) => (
        <LipSurface key={q.position} style={styles.questionCard}>
          <View style={styles.questionHeader}>
            <Text variant="label">Câu {q.position}</Text>
            <Badge
              label={q.isCorrect ? 'Đúng' : 'Sai'}
              tone={q.isCorrect ? 'success' : 'warning'}
            />
          </View>
          <Text variant="body">{q.prompt}</Text>
          <View style={styles.options}>
            {CHOICES.map((choice) => {
              const text = q.options[choice];
              if (!text) return null;
              let state: 'default' | 'correct' | 'incorrect' = 'default';
              if (choice === q.correctChoice) {
                state = 'correct';
              } else if (choice === q.chosen && !q.isCorrect) {
                state = 'incorrect';
              }
              return (
                <AnswerOption
                  key={choice}
                  choice={choice}
                  text={text}
                  state={state}
                  disabled
                />
              );
            })}
          </View>
          {q.explanation ? (
            <View style={styles.explanationBox}>
              <Text variant="caption" style={{ color: colors.inkSecondary }}>
                Giải thích: {q.explanation}
              </Text>
            </View>
          ) : null}
        </LipSurface>
      ))}

      <View style={styles.actions}>
        <LipButton accessibilityLabel="Làm lại bài tập" onPress={onRetry}>
          <Text variant="label" style={{ color: colors.primaryForeground }}>
            LÀM LẠI BÀI TẬP
          </Text>
        </LipButton>
        <LipButton
          accessibilityLabel="Quay lại thư viện"
          onPress={onBackToLibrary}
          fillColor={colors.surface}
          lipColor={colors.borderLipNeutral}
          borderColor={colors.borderNeutral}
        >
          <Text variant="label" style={{ color: colors.brandSecondary }}>
            QUAY LẠI THƯ VIỆN
          </Text>
        </LipButton>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.md,
  },
  questionCard: {
    padding: spacing.md,
    gap: spacing.sm,
  },
  questionHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  options: {
    gap: spacing.xs,
  },
  explanationBox: {
    backgroundColor: colors.subtle,
    borderRadius: radii.lg,
    padding: spacing.md,
  },
  actions: {
    gap: spacing.sm,
    marginTop: spacing.sm,
  },
});
