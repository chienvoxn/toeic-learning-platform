import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Avatar, Badge, HardShadow, ProgressBar, Text } from '@/components/atoms';
import { StreakCounter, XpChip } from '@/components/molecules';
import { borderWidths, colors, radii, spacing } from '@/theme';

export interface StudyHeaderProps {
  displayName: string;
  level: number;
  totalXp: number;
  xpIntoLevel: number;
  xpForNextLevel: number;
  currentStreak: number;
  longestStreak?: number;
}

export function StudyHeader({
  displayName,
  level,
  totalXp,
  xpIntoLevel,
  xpForNextLevel,
  currentStreak,
  longestStreak,
}: StudyHeaderProps) {
  const initials = displayName
    .split(/\s+/)
    .filter(Boolean)
    .map((part) => part[0])
    .join('');

  return (
    <HardShadow offset={3} borderRadius={radii.card}>
      <View style={styles.container}>
      <View style={styles.topRow}>
        <View style={styles.userRow}>
          <Avatar initials={initials || 'HV'} size="md" />
          <View style={styles.userInfo}>
            <Text variant="h2">{displayName}</Text>
            <Badge label={`Cấp ${level}`} tone="levelUp" />
          </View>
        </View>
        <View style={styles.chipsRow}>
          <XpChip xp={totalXp} />
          <StreakCounter
            currentStreak={currentStreak}
            longestStreak={longestStreak}
          />
        </View>
      </View>

      <View style={styles.levelProgress}>
        <View style={styles.levelLabels}>
          <Text variant="caption" tone="muted">
            Tiến độ lên cấp {level + 1}
          </Text>
          <Text variant="caption">
            {xpIntoLevel} / {xpForNextLevel} XP
          </Text>
        </View>
        <ProgressBar
          value={xpIntoLevel}
          max={xpForNextLevel}
          fillColor={colors.accentPrimary}
          accessibilityLabel={`Tiến độ cấp ${level}: ${xpIntoLevel} trên ${xpForNextLevel} XP`}
        />
      </View>
      </View>
    </HardShadow>
  );
}

const styles = StyleSheet.create({
  container: {
    backgroundColor: colors.surface,
    borderWidth: borderWidths.base,
    borderColor: colors.inkPrimary,
    borderRadius: radii.card,
    padding: spacing.lg,
    gap: spacing.md,
  },
  topRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: spacing.md,
  },
  userRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
  },
  userInfo: {
    gap: spacing.xs,
  },
  chipsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
  },
  levelProgress: {
    gap: spacing.xs,
  },
  levelLabels: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
});
