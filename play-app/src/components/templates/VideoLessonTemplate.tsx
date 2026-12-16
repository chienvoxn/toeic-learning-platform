import React from 'react';
import { ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { colors, spacing } from '@/theme';

export interface VideoLessonTemplateProps {
  header?: React.ReactNode;
  player: React.ReactNode;
  transcriptSection?: React.ReactNode;
  exerciseSection: React.ReactNode;
  toast?: React.ReactNode;
  viewportHeight?: number;
}

export function VideoLessonTemplate({
  header,
  player,
  transcriptSection,
  exerciseSection,
  toast,
  viewportHeight,
}: VideoLessonTemplateProps) {
  const { height } = useWindowDimensions();
  const effectiveHeight = viewportHeight ?? height;
  const stickyMaxHeight = Math.round(effectiveHeight * 0.48);

  return (
    <SafeAreaView style={styles.safeArea}>
      {toast ? <View style={styles.toastWrap}>{toast}</View> : null}
      <View
        testID="sticky-video-container"
        style={[styles.stickyTop, { maxHeight: stickyMaxHeight }]}
      >
        {player}
      </View>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        {header}
        {transcriptSection}
        {exerciseSection}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.canvas,
  },
  toastWrap: {
    paddingHorizontal: spacing.md,
    paddingTop: spacing.sm,
  },
  stickyTop: {
    paddingHorizontal: spacing.md,
    paddingTop: spacing.sm,
    overflow: 'hidden',
  },
  scrollContent: {
    padding: spacing.md,
    gap: spacing.lg,
    paddingBottom: spacing.xl,
  },
});
