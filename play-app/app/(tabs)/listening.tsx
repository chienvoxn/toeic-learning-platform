import React, { useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useRouter } from 'expo-router';
import { Chip, Text, TextInput } from '@/components/atoms';
import { LessonList } from '@/components/organisms';
import { useListeningCatalog } from '@/features/listening/useListeningCatalog';
import type { LessonSourceType } from '@/api';
import { colors, spacing } from '@/theme';

export default function ListeningLibraryScreen() {
  const router = useRouter();
  const [searchText, setSearchText] = useState('');
  const [sourceFilter, setSourceFilter] = useState<LessonSourceType | undefined>(
    undefined
  );

  const { lessons, isLoading, errorMessage, refetch } = useListeningCatalog({
    q: searchText,
    source: sourceFilter,
  });

  const listItems = lessons.map((item) => ({
    id: item.id,
    title: item.title,
    sourceType: item.source.type,
    level: item.level,
    topic: item.topic,
    hasTranscript: item.hasTranscript,
    hasExercises: item.hasExercises,
  }));

  return (
    <SafeAreaView style={styles.safeArea}>
      <ScrollView
        contentContainerStyle={styles.container}
        showsVerticalScrollIndicator={false}
      >
        <Text variant="h1">Luyện nghe</Text>
        <TextInput
          value={searchText}
          onChangeText={setSearchText}
          placeholder="Tìm kiếm bài nghe..."
          accessibilityLabel="Tìm kiếm bài nghe"
        />
        <View style={styles.filters}>
          <Chip
            label="Tất cả"
            selected={sourceFilter === undefined}
            onPress={() => setSourceFilter(undefined)}
          />
          <Chip
            label="YouTube"
            selected={sourceFilter === 'YOUTUBE'}
            onPress={() => setSourceFilter('YOUTUBE')}
          />
          <Chip
            label="Video MP4"
            selected={sourceFilter === 'UPLOAD'}
            onPress={() => setSourceFilter('UPLOAD')}
          />
        </View>

        <LessonList
          lessons={listItems}
          isLoading={isLoading}
          errorMessage={errorMessage}
          onRetry={() => void refetch()}
          onSelectLesson={(id) => router.push(`/listening/${id}`)}
        />
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.background,
  },
  container: {
    padding: spacing.lg,
    gap: spacing.md,
    paddingBottom: spacing.xl,
  },
  filters: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
  },
});
