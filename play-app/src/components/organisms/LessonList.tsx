import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Icon, LipButton, LipSurface, Spinner, Text } from '@/components/atoms';
import { LessonCard, type LessonCardProps } from '@/components/molecules';
import { colors, spacing } from '@/theme';

export type LessonListItem = Omit<LessonCardProps, 'onPress'>;

export interface LessonListProps {
  lessons: LessonListItem[];
  isLoading: boolean;
  errorMessage: string | null;
  onRetry: () => void;
  onSelectLesson: (id: string) => void;
}

export function LessonList({
  lessons,
  isLoading,
  errorMessage,
  onRetry,
  onSelectLesson,
}: LessonListProps) {
  if (isLoading) {
    return (
      <View style={styles.centered} accessibilityLabel="Đang tải danh sách bài nghe">
        <Spinner size="large" />
        <Text variant="caption" style={{ color: colors.mutedForeground }}>
          Đang tải danh sách bài nghe...
        </Text>
      </View>
    );
  }

  if (errorMessage) {
    return (
      <LipSurface style={styles.stateCard}>
        <Icon name="cloud-offline-outline" size={28} color={colors.accentReward} />
        <Text variant="body" style={styles.stateText}>
          {errorMessage}
        </Text>
        <LipButton
          accessibilityLabel="Thử lại"
          onPress={onRetry}
          fillColor={colors.surface}
          lipColor={colors.borderLipNeutral}
          borderColor={colors.borderNeutral}
          style={styles.retryBtn}
        >
          <Text variant="label" style={{ color: colors.brandSecondary }}>
            Thử lại
          </Text>
        </LipButton>
      </LipSurface>
    );
  }

  if (lessons.length === 0) {
    return (
      <LipSurface style={styles.stateCard}>
        <Icon name="headset-outline" size={28} color={colors.brandSecondary} />
        <Text variant="body" style={styles.stateText}>
          Chưa có bài nghe phù hợp. Thử đổi bộ lọc nhé!
        </Text>
      </LipSurface>
    );
  }

  return (
    <View style={styles.list}>
      {lessons.map((lesson) => (
        <LessonCard
          key={lesson.id}
          id={lesson.id}
          title={lesson.title}
          sourceType={lesson.sourceType}
          level={lesson.level}
          topic={lesson.topic}
          hasTranscript={lesson.hasTranscript}
          hasExercises={lesson.hasExercises}
          onPress={onSelectLesson}
        />
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  centered: {
    paddingVertical: spacing.xl,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.md,
  },
  stateCard: {
    padding: spacing.xl,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.md,
  },
  stateText: {
    color: colors.inkSecondary,
    textAlign: 'center',
  },
  retryBtn: {
    paddingHorizontal: spacing.xl,
  },
  list: {
    gap: spacing.md,
  },
});
