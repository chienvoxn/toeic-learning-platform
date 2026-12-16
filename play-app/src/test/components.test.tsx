import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react-native';
import {
  Badge,
  Button,
  Chip,
  ProgressBar,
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
import { DashboardTemplate } from '@/components/templates';

describe('Atomic Design Components', () => {
  it('renders Button and handles onPress', () => {
    const onPress = jest.fn();
    render(<Button label="Bắt đầu" onPress={onPress} />);
    const btn = screen.getByRole('button', { name: 'Bắt đầu' });
    fireEvent.press(btn);
    expect(onPress).toHaveBeenCalledTimes(1);
  });

  it('renders Chip and toggles onPress', () => {
    const onPress = jest.fn();
    render(<Chip label="50 XP" selected onPress={onPress} />);
    const chip = screen.getByRole('button', { name: '50 XP' });
    fireEvent.press(chip);
    expect(onPress).toHaveBeenCalledTimes(1);
  });

  it('renders TextInput with label and error', () => {
    render(<TextInput label="Email" error="Email không hợp lệ" />);
    expect(screen.getByText('Email')).toBeTruthy();
    expect(screen.getByText('Email không hợp lệ')).toBeTruthy();
  });

  it('renders Badge and ProgressBar with accessibility', () => {
    render(
      <>
        <Badge label="Cấp 3" tone="levelUp" />
        <ProgressBar value={40} max={100} accessibilityLabel="Tiến độ 40%" />
      </>
    );
    expect(screen.getByText('Cấp 3')).toBeTruthy();
    expect(screen.getByLabelText('Tiến độ 40%')).toBeTruthy();
  });

  it('renders gamified molecules', () => {
    render(
      <>
        <XpChip xp={250} />
        <StreakCounter currentStreak={4} longestStreak={10} />
        <DailyGoalRing todayXp={30} dailyGoalXp={50} />
        <StatTile label="Tổng XP" value="250" icon="sparkles" />
        <LessonCardPlaceholder
          title="Học từ"
          description="Sắp ra mắt"
          icon="albums"
        />
      </>
    );
    expect(screen.getByText('250 XP')).toBeTruthy();
    expect(screen.getByText('4 ngày')).toBeTruthy();
    expect(screen.getByText('Mục tiêu hôm nay')).toBeTruthy();
    expect(screen.getByText('Học từ')).toBeTruthy();
  });

  it('renders StudyHeader, BadgeShelf, and DashboardTemplate', () => {
    render(
      <DashboardTemplate
        header={
          <StudyHeader
            displayName="Minh"
            level={2}
            totalXp={120}
            xpIntoLevel={20}
            xpForNextLevel={200}
            currentStreak={3}
          />
        }
        goalSection={<DailyGoalRing todayXp={50} dailyGoalXp={50} completed />}
        badgesSection={
          <BadgeShelf
            badges={[{ code: 'L?n �n �?u ti�n', awardedAt: '2026-12-16T00:00:00Z' }]}
          />
        }
        actionsSection={<Text>Hành động</Text>}
      />
    );
    expect(screen.getByText('Minh')).toBeTruthy();
    expect(screen.getByText('L?n �n �?u ti�n')).toBeTruthy();
    expect(screen.getByText('Hoàn thành')).toBeTruthy();
  });
});
