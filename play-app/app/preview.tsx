import React, { useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import {
  Avatar,
  Badge,
  Button,
  Chip,
  Icon,
  ProgressBar,
  Spinner,
  Text,
  TextInput,
} from '@/components/atoms';
import {
  DailyGoalRing,
  LessonCardPlaceholder,
  StatTile,
  StreakCounter,
  XpChip,
} from '@/components/molecules';
import { BadgeShelf, StudyHeader } from '@/components/organisms';
import { colors, spacing } from '@/theme';

export default function DesignSystemPreviewScreen() {
  const [chipSelected, setChipSelected] = useState(true);
  const [sampleInput, setSampleInput] = useState('');

  return (
    <ScrollView
      style={styles.screen}
      contentContainerStyle={styles.content}
      showsVerticalScrollIndicator={false}
    >
      <Text variant="h1">Design System Preview</Text>
      <Text variant="body" tone="muted">
        Atoms, Molecules, và Organisms cho TOEIC Play
      </Text>

      <View style={styles.section}>
        <Text variant="h2">Atoms</Text>
        <View style={styles.row}>
          <Button label="Primary" onPress={() => {}} />
          <Button label="Secondary" variant="secondary" onPress={() => {}} />
          <Button label="Outline" variant="outline" onPress={() => {}} />
        </View>
        <View style={styles.row}>
          <Badge label="Neutral" />
          <Badge label="Success" tone="success" />
          <Badge label="Reward" tone="reward" />
          <Badge label="Level Up" tone="levelUp" />
        </View>
        <View style={styles.row}>
          <Avatar initials="HV" size="sm" />
          <Avatar initials="TP" size="md" />
          <Icon name="sparkles" size={24} />
          <Chip
            label="Mục tiêu 50 XP"
            selected={chipSelected}
            onPress={() => setChipSelected((prev) => !prev)}
          />
        </View>
        <ProgressBar value={65} max={100} />
        <TextInput
          label="Ví dụ TextInput"
          value={sampleInput}
          onChangeText={setSampleInput}
          placeholder="Nhập nội dung..."
        />
        <Spinner label="Spinner mẫu" size="small" />
      </View>

      <View style={styles.section}>
        <Text variant="h2">Molecules</Text>
        <View style={styles.row}>
          <XpChip xp={320} />
          <StreakCounter currentStreak={5} longestStreak={12} />
        </View>
        <DailyGoalRing todayXp={35} dailyGoalXp={50} />
        <View style={styles.row}>
          <StatTile label="Tổng XP" value="320" icon="sparkles" tone="reward" />
          <StatTile label="Chuỗi" value="5 ngày" icon="flame" tone="streak" />
        </View>
        <LessonCardPlaceholder
          title="Ôn tập từ vựng"
          description="Thẻ ghi nhớ SM-2"
          icon="albums"
        />
      </View>

      <View style={styles.section}>
        <Text variant="h2">Organisms</Text>
        <StudyHeader
          displayName="Học viên TOEIC"
          level={3}
          totalXp={320}
          xpIntoLevel={20}
          xpForNextLevel={300}
          currentStreak={5}
          longestStreak={12}
        />
        <BadgeShelf
          badges={[
            { code: 'FIRST_REVIEW', awardedAt: '2026-12-16T00:00:00Z' },
            { code: 'STREAK_3', awardedAt: '2026-12-16T00:00:00Z' },
          ]}
        />
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  screen: {
    flex: 1,
    backgroundColor: colors.background,
  },
  content: {
    padding: spacing.lg,
    gap: spacing.xl,
    paddingBottom: spacing.xxxl,
  },
  section: {
    gap: spacing.md,
  },
  row: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: spacing.sm,
  },
});
