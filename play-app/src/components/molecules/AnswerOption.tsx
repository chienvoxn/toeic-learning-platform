import React from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Icon, LipSurface, Text } from '@/components/atoms';
import { colors, radii, spacing } from '@/theme';

export type AnswerOptionState = 'default' | 'selected' | 'correct' | 'incorrect';

export interface AnswerOptionProps {
  choice: 'A' | 'B' | 'C' | 'D';
  text: string;
  state?: AnswerOptionState;
  disabled?: boolean;
  onSelect?: (choice: 'A' | 'B' | 'C' | 'D') => void;
}

export function AnswerOption({
  choice,
  text,
  state = 'default',
  disabled = false,
  onSelect,
}: AnswerOptionProps) {
  const statusText =
    state === 'correct'
      ? 'Đúng'
      : state === 'incorrect'
        ? 'Sai'
        : state === 'selected'
          ? 'Đã chọn'
          : '';

  const surfaceColors =
    state === 'selected'
      ? {
          fill: colors.primaryLight,
          border: colors.brandSecondary,
          lip: colors.brandSecondaryLip,
        }
      : state === 'correct'
        ? {
            fill: colors.srsGoodTint,
            border: colors.srsGood,
            lip: colors.srsGoodLip,
          }
        : state === 'incorrect'
          ? {
              fill: colors.srsAgainTint,
              border: colors.srsAgain,
              lip: colors.srsAgainLip,
            }
          : {
              fill: colors.surface,
              border: colors.borderNeutral,
              lip: colors.borderLipNeutral,
            };

  return (
    <LipSurface
      fillColor={surfaceColors.fill}
      borderColor={surfaceColors.border}
      lipColor={surfaceColors.lip}
      radius={radii.lg}
      testID={`answer-option-${choice}-${state}`}
    >
      <Pressable
        onPress={onSelect ? () => onSelect(choice) : undefined}
        disabled={disabled || !onSelect}
        accessibilityRole="button"
        accessibilityLabel={`Đáp án ${choice}: ${text}${statusText ? `, ${statusText}` : ''}`}
        accessibilityState={{ selected: state === 'selected', disabled }}
        style={({ pressed }) => [styles.container, pressed && !disabled && styles.pressed]}
      >
        <View
          style={[
            styles.choiceBadge,
            state === 'selected' && styles.choiceSelected,
            state === 'correct' && styles.choiceCorrect,
            state === 'incorrect' && styles.choiceIncorrect,
          ]}
        >
          <Text
            variant="label"
            style={{ color: state === 'default' ? colors.foreground : colors.primaryForeground }}
          >
            {choice}
          </Text>
        </View>
        <Text variant="body" style={styles.label}>
          {text}
        </Text>
        {state === 'selected' ? (
          <Icon name="checkmark-circle" size={18} color={colors.brandSecondary} />
        ) : null}
        {state === 'correct' ? (
          <View style={styles.statusTag}>
            <Icon name="checkmark-circle" size={18} color={colors.srsGood} />
            <Text variant="caption" style={{ color: colors.srsGood }}>
              Đúng
            </Text>
          </View>
        ) : null}
        {state === 'incorrect' ? (
          <View style={styles.statusTag}>
            <Icon name="close-circle" size={18} color={colors.srsAgain} />
            <Text variant="caption" style={{ color: colors.srsAgain }}>
              Sai
            </Text>
          </View>
        ) : null}
      </Pressable>
    </LipSurface>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.sm,
    padding: spacing.sm,
    minHeight: spacing.huge,
  },
  pressed: {
    opacity: 0.85,
  },
  choiceBadge: {
    width: 28,
    height: 28,
    borderRadius: radii.pill,
    backgroundColor: colors.subtle,
    alignItems: 'center',
    justifyContent: 'center',
  },
  choiceSelected: {
    backgroundColor: colors.accentPrimary,
  },
  choiceCorrect: {
    backgroundColor: colors.srsGood,
  },
  choiceIncorrect: {
    backgroundColor: colors.srsAgain,
  },
  statusTag: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.xs,
  },
  label: {
    flex: 1,
  },
});
