import React from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useRouter } from 'expo-router';
import { Button, Spinner, Text } from '@/components/atoms';
import { DeckList } from '@/components/organisms';
import { useVocabularyDecks } from '@/features/vocabulary/useVocabularyDecks';
import { colors, spacing } from '@/theme';

export default function VocabularyLibraryScreen() {
  const router = useRouter();
  const { data: decks, isLoading, isError, refetch } = useVocabularyDecks();

  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          <Text variant="h1">Thư viện từ vựng</Text>
          <Text variant="body" tone="muted">
            Chọn bộ từ vựng để ôn tập theo phương pháp lặp lại ngắt quãng SM-2.
          </Text>

          {isLoading ? <Spinner label="Đang tải bộ từ vựng..." /> : null}

          {isError ? (
            <View style={styles.errorBox}>
              <Text variant="body">
                Không thể tải danh sách bộ từ vựng. Vui lòng thử lại.
              </Text>
              <Button
                label="Thử lại"
                onPress={() => void refetch()}
                variant="secondary"
                accessibilityLabel="Thử lại tải danh sách bộ từ vựng"
              />
            </View>
          ) : null}

          {!isLoading && !isError && decks ? (
            <DeckList
              decks={decks}
              onSelectDeck={(deckId) => router.push(`/vocabulary/${deckId}`)}
            />
          ) : null}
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
  errorBox: {
    gap: spacing.md,
  },
});
