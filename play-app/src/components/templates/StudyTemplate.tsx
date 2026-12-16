import React from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { colors, spacing } from '@/theme';

export interface StudyTemplateProps {
  header: React.ReactNode;
  toast?: React.ReactNode;
  banner?: React.ReactNode;
  children: React.ReactNode;
}

export function StudyTemplate({
  header,
  toast,
  banner,
  children,
}: StudyTemplateProps) {
  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          {header}
          {toast ? <View style={styles.toastRow}>{toast}</View> : null}
          {banner ? <View>{banner}</View> : null}
          {children}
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
    maxWidth: 640,
    alignSelf: 'center',
    gap: spacing.lg,
  },
  toastRow: {
    alignItems: 'center',
  },
});
