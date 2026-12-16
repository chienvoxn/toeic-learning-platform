import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Badge, Icon, Text } from '@/components/atoms';
import { colors, radii, shadows, spacing } from '@/theme';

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
  const a11yLabel = `${title}, nguồn ${sourceLabel}${level ? `, trình độ ${level}` : ''}`;

  return (
    <Pressable
      onPress={() => onPress(id)}
      accessibilityRole="button"
      accessibilityLabel={a11yLabel}
      style={({ pressed }) => [styles.card, pressed && styles.pressed]}
    >
      <View style={styles.header}>
        <View style={styles.iconBox}>
          <Icon
            name={sourceType === 'YOUTUBE' ? 'logo-youtube' : 'videocam'}
            size={20}
            color={sourceType === 'YOUTUBE' ? colors.destructive : colors.primary}
          />
        </View>
        <View style={styles.titleWrap}>
          <Text variant="h3" numberOfLines={2}>
            {title}
          </Text>
        </View>
        <Icon name="chevron-forward" size={18} color={colors.mutedForeground} />
      </View>

      <View style={styles.badges}>
        <Badge label={sourceLabel} tone={sourceType === 'YOUTUBE' ? 'warning' : 'primary'} />
        {level ? <Badge label={level} tone="neutral" /> : null}
        {topic ? <Badge label={topic} tone="neutral" /> : null}
        {hasTranscript ? <Badge label="Transcript" tone="success" /> : null}
        {hasExercises ? <Badge label="Bài tập +XP" tone="reward" /> : null}
      </View>
    </Pressable>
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
    minHeight: 44,
    ...shadows.subtle,
  },
  pressed: {
    opacity: 0.85,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.sm,
  },
  iconBox: {
    width: 40,
    height: 40,
    borderRadius: radii.md,
    backgroundColor: colors.muted,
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
