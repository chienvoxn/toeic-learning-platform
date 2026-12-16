import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Button, Spinner, Text } from '@/components/atoms';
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
      <View style={styles.centered}>
        <Text variant="body" style={{ color: colors.destructive }}>
          {errorMessage}
        </Text>
        <Button label="Thử lại" onPress={onRetry} variant="outline" />
      </View>
    );
  }

  if (lessons.length === 0) {
    return (
      <View style={styles.centered}>
        <Text variant="body" style={{ color: colors.mutedForeground }}>
          Chưa có bài nghe công khai nào.
        </Text>
      </View>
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
  list: {
    gap: spacing.md,
  },
});
