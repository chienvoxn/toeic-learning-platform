import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Button, Spinner, Text } from '@/components/atoms';
import {
  DailyGoalRing,
  LessonCardPlaceholder,
  StatTile,
} from '@/components/molecules';
import { BadgeShelf, StudyHeader } from '@/components/organisms';
import { DashboardTemplate } from '@/components/templates';
import { useAuth } from '@/features/auth/AuthContext';
import { isGameUnavailableError, useGameMe } from '@/features/game/useGameMe';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export default function HomeDashboardScreen() {
  const { isAuthenticated, userEmail } = useAuth();
  const { data, isLoading, isError, error, refetch } = useGameMe(isAuthenticated);

  if (isLoading) {
    return (
      <View style={styles.center}>
        <Spinner label="Đang tải tiến độ học tập..." />
      </View>
    );
  }

  if (isError || !data) {
    const unavailable = isGameUnavailableError(error);
    return (
      <View style={styles.center}>
        <View style={[styles.fallbackCard, shadows.brutal]}>
          <Text variant="h2">
            {unavailable ? 'Chưa sẵn sàng' : 'Không thể tải dữ liệu'}
          </Text>
          <Text variant="body" tone="muted">
            {unavailable
              ? 'Dịch vụ gamification đang được cập nhật hoặc chưa kết nối. Bạn vẫn có thể khám phá giao diện.'
              : 'Đã xảy ra lỗi khi tải tiến độ. Vui lòng thử lại.'}
          </Text>
          <Button label="Thử lại" onPress={() => void refetch()} />
        </View>
      </View>
    );
  }

  const displayName = userEmail ? userEmail.split('@')[0] : 'Học viên';

  return (
    <DashboardTemplate
      header={
        <StudyHeader
          displayName={displayName}
          level={data.level}
          totalXp={data.totalXp}
          xpIntoLevel={data.xpIntoLevel}
          xpForNextLevel={data.xpForNextLevel}
          currentStreak={data.currentStreak}
          longestStreak={data.longestStreak}
        />
      }
      goalSection={
        <DailyGoalRing
          todayXp={data.todayXp}
          dailyGoalXp={data.dailyGoalXp}
          completed={data.goalCompletedToday}
        />
      }
      statsSection={
        <>
          <StatTile
            label="Tổng XP"
            value={`${data.totalXp}`}
            icon="sparkles"
            tone="reward"
          />
          <StatTile
            label="Kỷ lục chuỗi"
            value={`${data.longestStreak} ngày`}
            icon="flame"
            tone="streak"
          />
        </>
      }
      badgesSection={<BadgeShelf badges={data.badges} />}
      actionsSection={
        <View style={styles.actions}>
          <LessonCardPlaceholder
            title="Ôn tập từ vựng (SM-2)"
            description="Luyện flashcard thông minh theo lịch nhắc."
            icon="albums"
            badgeLabel="Sắp có (G4)"
          />
          <LessonCardPlaceholder
            title="Luyện nghe TOEIC"
            description="Xem video và làm bài tập nghe có chấm điểm."
            icon="headset"
            badgeLabel="Sắp có (G5)"
          />
        </View>
      }
    />
  );
}

const styles = StyleSheet.create({
  center: {
    flex: 1,
    backgroundColor: colors.background,
    justifyContent: 'center',
    alignItems: 'center',
    padding: spacing.lg,
  },
  fallbackCard: {
    width: '100%',
    maxWidth: 420,
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.xl,
    gap: spacing.md,
  },
  actions: {
    gap: spacing.md,
  },
});
