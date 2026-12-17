import React, { useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { Badge, Button, Spinner, Text } from '@/components/atoms';
import { useDeckDetail } from '@/features/vocabulary/useDeckDetail';
import { useCopyDeck } from '@/features/vocabulary/useMyDeckMutations';
import { formatVocabularyError } from '@/features/vocabulary/validation';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

export default function VocabularyDeckDetailScreen() {
  const { deckId } = useLocalSearchParams<{ deckId: string }>();
  const router = useRouter();
  const resolvedDeckId = Array.isArray(deckId) ? deckId[0] : (deckId ?? '');
  const { data, isLoading, isError, refetch } = useDeckDetail(resolvedDeckId);
  const copyDeckMutation = useCopyDeck();
  const [copyError, setCopyError] = useState<string | null>(null);
  const isCopyingRef = useRef(false);

  const handleCopyDeck = async () => {
    if (!data || isCopyingRef.current) return;
    setCopyError(null);
    isCopyingRef.current = true;
    try {
      const copied = await copyDeckMutation.mutateAsync({
        deckId: data.deck.deckId,
      });
      router.push(`/vocabulary/mine/${copied.deck.deckId}`);
    } catch (err) {
      setCopyError(formatVocabularyError(err));
    } finally {
      isCopyingRef.current = false;
    }
  };

  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          {isLoading ? <Spinner label="Đang tải chi tiết bộ từ..." /> : null}

          {isError ? (
            <View style={[styles.card, shadows.brutal]}>
              <Text variant="h2">Không thể tải bộ từ</Text>
              <Text variant="body" tone="muted">
                Bộ từ vựng không còn khả dụng hoặc đã xảy ra lỗi tạm thời.
              </Text>
              <Button
                label="Thử lại"
                onPress={() => void refetch()}
                variant="secondary"
                accessibilityLabel="Thử lại tải chi tiết bộ từ"
              />
              <Button
                label="Về thư viện"
                onPress={() => router.replace('/(tabs)/vocabulary')}
                variant="outline"
                accessibilityLabel="Quay về thư viện từ vựng"
              />
            </View>
          ) : null}

          {data ? (
            <View style={[styles.card, shadows.brutal]}>
              <View style={styles.headerRow}>
                <Text variant="h1" style={styles.title}>
                  {data.deck.title}
                </Text>
                <Badge label={data.deck.cefrLevel} tone="levelUp" />
              </View>

              {data.deck.description ? (
                <Text variant="body" tone="muted">
                  {data.deck.description}
                </Text>
              ) : null}

              <View style={styles.statsRow}>
                <Badge label={`Mới: ${data.deck.newCards}`} tone="primary" />
                <Badge
                  label={`Đến hạn: ${data.deck.dueCards}`}
                  tone="warning"
                />
                <Badge label={`Tổng: ${data.deck.totalCards}`} />
              </View>

              {data.deck.license || data.deck.authorAttribution ? (
                <Text variant="caption" tone="muted">
                  {[
                    data.deck.license ? `Giấy phép: ${data.deck.license}` : null,
                    data.deck.authorAttribution
                      ? `Nguồn: ${data.deck.authorAttribution}`
                      : null,
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </Text>
              ) : null}

              {copyError ? (
                <Text variant="body" tone="danger">
                  {copyError}
                </Text>
              ) : null}

              <Button
                label="Bắt đầu học"
                onPress={() => router.push(`/study/${data.deck.deckId}`)}
                variant="primary"
                accessibilityLabel={`Bắt đầu học bộ từ ${data.deck.title}`}
              />

              <Button
                label={
                  copyDeckMutation.isPending
                    ? 'Đang sao chép...'
                    : 'SAO CHÉP VỀ BỘ CỦA TÔI'
                }
                onPress={() => void handleCopyDeck()}
                disabled={copyDeckMutation.isPending}
                variant="secondary"
                accessibilityLabel={`Sao chép bộ từ ${data.deck.title} về bộ của tôi`}
              />
            </View>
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
  card: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.xl,
    gap: spacing.md,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: spacing.sm,
  },
  title: {
    flex: 1,
  },
  statsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
});
