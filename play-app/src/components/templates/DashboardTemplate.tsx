import React from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { colors, spacing } from '@/theme';

export interface DashboardTemplateProps {
  header: React.ReactNode;
  goalSection: React.ReactNode;
  statsSection?: React.ReactNode;
  badgesSection: React.ReactNode;
  actionsSection?: React.ReactNode;
}

export function DashboardTemplate({
  header,
  goalSection,
  statsSection,
  badgesSection,
  actionsSection,
}: DashboardTemplateProps) {
  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          {header}
          {goalSection}
          {statsSection ? <View style={styles.row}>{statsSection}</View> : null}
          {badgesSection}
          {actionsSection}
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.background,
  },
  scrollContent: {
    padding: spacing.lg,
    paddingBottom: spacing.xxxl,
  },
  inner: {
    width: '100%',
    maxWidth: 720,
    alignSelf: 'center',
    gap: spacing.lg,
  },
  row: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.md,
  },
});
