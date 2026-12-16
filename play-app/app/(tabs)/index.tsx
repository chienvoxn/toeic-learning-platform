import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { useRouter } from 'expo-router';
import { Button, Icon, Spinner, Text } from '@/components/atoms';
import {
  DailyGoalRing,
  StatTile,
} from '@/components/molecules';
import { BadgeShelf, StudyHeader } from '@/components/organisms';
import { DashboardTemplate } from '@/components/templates';
import { useAuth } from '@/features/auth/AuthContext';
import { isGameUnavailableError, useGameMe } from '@/features/game/useGameMe';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export default function HomeDashboardScreen() {
  const router = useRouter();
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
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Ôn tập từ vựng"
            onPress={() => router.push('/(tabs)/vocabulary')}
            style={({ pressed }) => [
              styles.actionCard,
              shadows.brutal,
              pressed && styles.actionCardPressed,
            ]}
          >
            <View style={styles.actionIconWrap}>
              <Icon name="albums" size={24} color={colors.foreground} />
            </View>
            <View style={styles.actionBody}>
              <Text variant="h3">Ôn tập từ vựng</Text>
              <Text variant="caption" tone="muted">
                Luyện flashcard thông minh theo lịch nhắc.
              </Text>
            </View>
            <Icon name="chevron-forward" size={20} color={colors.mutedForeground} />
          </Pressable>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Luyện nghe"
            onPress={() => router.push('/(tabs)/listening')}
            style={({ pressed }) => [
              styles.actionCard,
              shadows.brutal,
              pressed && styles.actionCardPressed,
            ]}
          >
            <View style={styles.actionIconWrap}>
              <Icon name="headset" size={24} color={colors.foreground} />
            </View>
            <View style={styles.actionBody}>
              <Text variant="h3">Luyện nghe</Text>
              <Text variant="caption" tone="muted">
                Xem video và làm bài tập nghe có chấm điểm.
              </Text>
            </View>
            <Icon name="chevron-forward" size={20} color={colors.mutedForeground} />
          </Pressable>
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
  actionCard: {
    flexDirection: 'row',
    alignItems: 'center',
    minHeight: 64,
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.lg,
    padding: spacing.md,
    gap: spacing.md,
  },
  actionCardPressed: {
    opacity: 0.85,
  },
  actionIconWrap: {
    width: 44,
    height: 44,
    borderRadius: radii.md,
    backgroundColor: colors.muted,
    alignItems: 'center',
    justifyContent: 'center',
  },
  actionBody: {
    flex: 1,
    gap: spacing.xs,
  },
});
