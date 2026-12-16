import React from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { colors, spacing } from '@/theme';

export interface VideoLessonTemplateProps {
  header?: React.ReactNode;
  player: React.ReactNode;
  exerciseSection: React.ReactNode;
  toast?: React.ReactNode;
}

export function VideoLessonTemplate({
  header,
  player,
  exerciseSection,
  toast,
}: VideoLessonTemplateProps) {
  return (
    <SafeAreaView style={styles.safeArea}>
      {toast ? <View style={styles.toastWrap}>{toast}</View> : null}
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        {header}
        {player}
        {exerciseSection}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.background,
  },
  toastWrap: {
    paddingHorizontal: spacing.md,
    paddingTop: spacing.sm,
  },
  scrollContent: {
    padding: spacing.md,
    gap: spacing.lg,
    paddingBottom: spacing.xl,
  },
});
