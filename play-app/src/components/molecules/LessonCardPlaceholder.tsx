import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Badge, Icon, IconName, Text } from '@/components/atoms';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export interface LessonCardPlaceholderProps {
  title: string;
  description: string;
  icon: IconName;
  badgeLabel?: string;
  onPress?: () => void;
}

export function LessonCardPlaceholder({
  title,
  description,
  icon,
  badgeLabel = 'Sắp có',
  onPress,
}: LessonCardPlaceholderProps) {
  const card = (
    <View style={[styles.card, shadows.brutalSm]}>
      <View style={styles.iconBox}>
        <Icon name={icon} size={22} color={colors.foreground} />
      </View>
      <View style={styles.content}>
        <View style={styles.titleRow}>
          <Text variant="h3">{title}</Text>
          <Badge label={badgeLabel} tone="neutral" />
        </View>
        <Text variant="body" tone="muted">
          {description}
        </Text>
      </View>
    </View>
  );

  if (!onPress) {
    return (
      <View accessible accessibilityLabel={`${title} - ${badgeLabel}`}>
        {card}
      </View>
    );
  }

  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={`${title} - ${badgeLabel}`}
      style={styles.pressable}
    >
      {card}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  pressable: {
    minHeight: spacing.huge,
  },
  card: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.lg,
    padding: spacing.lg,
  },
  iconBox: {
    width: spacing.huge,
    height: spacing.huge,
    borderRadius: radii.md,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    backgroundColor: colors.muted,
    alignItems: 'center',
    justifyContent: 'center',
  },
  content: {
    flex: 1,
    gap: spacing.xs,
  },
  titleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: spacing.sm,
  },
});
