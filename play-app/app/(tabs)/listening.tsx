import React from 'react';
import { StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Text } from '@/components/atoms';
import { LessonCardPlaceholder } from '@/components/molecules';
import { colors, spacing } from '@/theme';

export default function ListeningPlaceholderScreen() {
  return (
    <SafeAreaView style={styles.safeArea}>
      <View style={styles.container}>
        <Text variant="h1">Luyện nghe</Text>
        <LessonCardPlaceholder
          title="Bài học nghe & Dictation"
          description="Tính năng luyện nghe tương tác sẽ ra mắt ở giai đoạn G5."
          icon="headset"
          badgeLabel="Sắp có"
        />
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.background,
  },
  container: {
    flex: 1,
    padding: spacing.lg,
    gap: spacing.lg,
  },
});
