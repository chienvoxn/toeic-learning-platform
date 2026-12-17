import React from 'react';
import { StyleSheet, View } from 'react-native';
import { TextInput } from '@/components/atoms';
import { spacing } from '@/theme';

export interface CardFormValues {
  englishWord: string;
  ipa: string;
  partOfSpeech: string;
  vietnameseMeaning: string;
  exampleSentenceEn: string;
  exampleSentenceVi: string;
  toeicTip: string;
}

export interface CardFormFieldsProps {
  values: CardFormValues;
  onChange: (next: CardFormValues) => void;
  disabled?: boolean;
}

export function CardFormFields({
  values,
  onChange,
  disabled = false,
}: CardFormFieldsProps) {
  return (
    <View style={styles.container}>
      <TextInput
        label="Từ tiếng Anh *"
        value={values.englishWord}
        onChangeText={(englishWord) => onChange({ ...values, englishWord })}
        placeholder="Ví dụ: negotiate"
        editable={!disabled}
        accessibilityLabel="Từ tiếng Anh"
      />
      <TextInput
        label="Nghĩa tiếng Việt *"
        value={values.vietnameseMeaning}
        onChangeText={(vietnameseMeaning) =>
          onChange({ ...values, vietnameseMeaning })
        }
        placeholder="Ví dụ: đàm phán, thương lượng"
        editable={!disabled}
        accessibilityLabel="Nghĩa tiếng Việt"
      />
      <TextInput
        label="Phiên âm IPA"
        value={values.ipa}
        onChangeText={(ipa) => onChange({ ...values, ipa })}
        placeholder="Ví dụ: /nɪˈɡoʊ.ʃi.eɪt/"
        editable={!disabled}
        accessibilityLabel="Phiên âm IPA"
      />
      <TextInput
        label="Từ loại"
        value={values.partOfSpeech}
        onChangeText={(partOfSpeech) => onChange({ ...values, partOfSpeech })}
        placeholder="Ví dụ: verb, noun, adj"
        editable={!disabled}
        accessibilityLabel="Từ loại"
      />
      <TextInput
        label="Ví dụ tiếng Anh"
        value={values.exampleSentenceEn}
        onChangeText={(exampleSentenceEn) =>
          onChange({ ...values, exampleSentenceEn })
        }
        placeholder="Câu ví dụ bằng tiếng Anh"
        multiline
        editable={!disabled}
        accessibilityLabel="Ví dụ tiếng Anh"
      />
      <TextInput
        label="Ví dụ tiếng Việt"
        value={values.exampleSentenceVi}
        onChangeText={(exampleSentenceVi) =>
          onChange({ ...values, exampleSentenceVi })
        }
        placeholder="Nghĩa câu ví dụ"
        multiline
        editable={!disabled}
        accessibilityLabel="Ví dụ tiếng Việt"
      />
      <TextInput
        label="Mẹo TOEIC"
        value={values.toeicTip}
        onChangeText={(toeicTip) => onChange({ ...values, toeicTip })}
        placeholder="Ghi chú ngữ cảnh hoặc bẫy thường gặp"
        multiline
        editable={!disabled}
        accessibilityLabel="Mẹo TOEIC"
      />
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.md,
  },
});
