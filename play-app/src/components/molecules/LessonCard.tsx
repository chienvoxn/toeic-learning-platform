import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Badge, Icon, LipSurface, Text } from '@/components/atoms';
import { borderWidths, colors, radii, spacing } from '@/theme';

const LEVEL_LABELS: Record<string, string> = {
  BEGINNER: 'Cơ bản',
  INTERMEDIATE: 'Trung cấp',
  ADVANCED: 'Nâng cao',
};

export interface LessonCardProps {
  id: string;
  title: string;
  sourceType: 'YOUTUBE' | 'UPLOAD';
  level?: string | null;
  topic?: string | null;
  hasTranscript?: boolean;
  hasExercises?: boolean;
  onPress: (id: string) => void;
}

export function LessonCard({
  id,
  title,
  sourceType,
  level,
  topic,
  hasTranscript,
  hasExercises,
  onPress,
}: LessonCardProps) {
  const sourceLabel = sourceType === 'YOUTUBE' ? 'YouTube' : 'Video MP4';
  const levelLabel = level ? LEVEL_LABELS[level] ?? level : null;
  const a11yLabel = `${title}, nguồn ${sourceLabel}${levelLabel ? `, trình độ ${levelLabel}` : ''}`;

  return (
    <LipSurface testID={`lesson-card-${id}`}>
      <Pressable
        onPress={() => onPress(id)}
        accessibilityRole="button"
        accessibilityLabel={a11yLabel}
        style={({ pressed }) => [styles.card, pressed && styles.pressed]}
      >
        <View style={styles.header}>
          <View
            style={[
              styles.iconBox,
              {
                backgroundColor:
                  sourceType === 'YOUTUBE' ? colors.accentRewardTint : colors.primaryLight,
              },
            ]}
          >
            <Icon
              name={sourceType === 'YOUTUBE' ? 'logo-youtube' : 'videocam'}
              size={20}
              color={sourceType === 'YOUTUBE' ? colors.accentRewardLip : colors.brandSecondary}
            />
          </View>
          <View style={styles.titleWrap}>
            <Text variant="h2" numberOfLines={2}>
              {title}
            </Text>
          </View>
          <Icon name="chevron-forward" size={18} color={colors.inkSecondary} />
        </View>

        <View style={styles.badges}>
          <Badge label={sourceLabel} tone={sourceType === 'YOUTUBE' ? 'warning' : 'primary'} />
          {levelLabel ? <Badge label={levelLabel} tone="reward" /> : null}
          {topic ? <Badge label={topic} tone="neutral" /> : null}
          {hasTranscript ? <Badge label="Transcript" tone="success" /> : null}
          {hasExercises ? <Badge label="Bài tập +XP" tone="reward" /> : null}
        </View>
      </Pressable>
    </LipSurface>
  );
}

const styles = StyleSheet.create({
  card: {
    padding: spacing.lg,
    gap: spacing.sm,
    minHeight: spacing.huge,
  },
  pressed: {
    opacity: 0.9,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.sm,
  },
  iconBox: {
    width: spacing.huge,
    height: spacing.huge,
    borderRadius: radii.md,
    borderWidth: borderWidths.thin,
    borderColor: colors.borderNeutral,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titleWrap: {
    flex: 1,
  },
  badges: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
});
