import React from 'react';
import { StyleSheet, View } from 'react-native';
import { Chip, Text, TextInput } from '@/components/atoms';
import { spacing } from '@/theme';

export interface DeckFormValues {
  title: string;
  description: string;
  category: string;
  cefrLevel: string;
}

export interface DeckFormFieldsProps {
  values: DeckFormValues;
  categories: readonly string[];
  cefrLevels: readonly string[];
  onChange: (next: DeckFormValues) => void;
  disabled?: boolean;
}

export function DeckFormFields({
  values,
  categories,
  cefrLevels,
  onChange,
  disabled = false,
}: DeckFormFieldsProps) {
  return (
    <View style={styles.container}>
      <TextInput
        label="Tên bộ từ *"
        value={values.title}
        onChangeText={(title) => onChange({ ...values, title })}
        placeholder="Ví dụ: Từ vựng Hợp đồng TOEIC"
        editable={!disabled}
        accessibilityLabel="Tên bộ từ"
      />

      <TextInput
        label="Mô tả"
        value={values.description}
        onChangeText={(description) => onChange({ ...values, description })}
        placeholder="Mô tả ngắn gọn nội dung bộ từ"
        multiline
        editable={!disabled}
        accessibilityLabel="Mô tả bộ từ"
      />

      <View style={styles.group}>
        <Text variant="label">Chủ đề</Text>
        <View style={styles.chipRow}>
          {categories.map((cat) => (
            <Chip
              key={cat}
              label={cat}
              selected={values.category === cat}
              onPress={() => {
                if (!disabled) onChange({ ...values, category: cat });
              }}
              accessibilityLabel={`Chủ đề ${cat}`}
            />
          ))}
        </View>
      </View>

      <View style={styles.group}>
        <Text variant="label">Trình độ CEFR</Text>
        <View style={styles.chipRow}>
          {cefrLevels.map((level) => (
            <Chip
              key={level}
              label={level}
              selected={values.cefrLevel === level}
              onPress={() => {
                if (!disabled) onChange({ ...values, cefrLevel: level });
              }}
              accessibilityLabel={`Trình độ ${level}`}
            />
          ))}
        </View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.md,
  },
  group: {
    gap: spacing.xs,
  },
  chipRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
});
