import React, { useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useRouter } from 'expo-router';
import {
  Button,
  Chip,
  LipSurface,
  Spinner,
  Text,
} from '@/components/atoms';
import { DeckFormFields, DeckFormValues } from '@/components/molecules';
import { DeckList, MyDeckList } from '@/components/organisms';
import { DeckStatus } from '@/api/types';
import { useVocabularyDecks } from '@/features/vocabulary/useVocabularyDecks';
import { useMyDecks } from '@/features/vocabulary/useMyDecks';
import {
  useCreateDeck,
  useTransitionDeck,
} from '@/features/vocabulary/useMyDeckMutations';
import {
  DECK_CATEGORIES,
  CEFR_LEVELS,
  DECK_FIELD_LIMITS,
  formatVocabularyError,
  validatePlainText,
} from '@/features/vocabulary/validation';
import { colors, spacing } from '@/theme';

type VocabularySegment = 'library' | 'mine';

const INITIAL_DECK_FORM: DeckFormValues = {
  title: '',
  description: '',
  category: 'BUSINESS',
  cefrLevel: 'B1',
};

export default function VocabularyLibraryScreen() {
  const router = useRouter();
  const [segment, setSegment] = useState<VocabularySegment>('library');
  const [myStatus, setMyStatus] = useState<DeckStatus>('ACTIVE');
  const [showCreateForm, setShowCreateForm] = useState(false);
  const [formValues, setFormValues] = useState<DeckFormValues>(INITIAL_DECK_FORM);
  const [formError, setFormError] = useState<string | null>(null);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [restoringDeckId, setRestoringDeckId] = useState<string | null>(null);

  const isSubmittingRef = useRef(false);

  const {
    data: decks,
    isLoading,
    isError,
    refetch,
  } = useVocabularyDecks();

  const {
    data: myDecks,
    isLoading: isMyLoading,
    isError: isMyError,
    error: myError,
    refetch: refetchMyDecks,
  } = useMyDecks(myStatus, segment === 'mine');

  const createDeckMutation = useCreateDeck();
  const restoreDeckMutation = useTransitionDeck(restoringDeckId ?? '');

  const handleCreateDeck = async () => {
    if (isSubmittingRef.current) return;

    const titleErr = validatePlainText(
      formValues.title,
      'Tên bộ từ',
      DECK_FIELD_LIMITS.title,
      true
    );
    if (titleErr) {
      setFormError(titleErr);
      return;
    }
    const descErr = validatePlainText(
      formValues.description,
      'Mô tả',
      DECK_FIELD_LIMITS.description,
      false
    );
    if (descErr) {
      setFormError(descErr);
      return;
    }

    setFormError(null);
    setActionMessage(null);
    isSubmittingRef.current = true;

    try {
      const created = await createDeckMutation.mutateAsync({
        title: formValues.title.trim(),
        description: formValues.description.trim() || undefined,
        category: formValues.category,
        cefrLevel: formValues.cefrLevel,
      });
      setFormValues(INITIAL_DECK_FORM);
      setShowCreateForm(false);
      router.push(`/vocabulary/mine/${created.deck.deckId}`);
    } catch (err) {
      setFormError(formatVocabularyError(err));
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleRestoreDeck = async (deckId: string) => {
    if (isSubmittingRef.current) return;
    const target = myDecks?.find((d) => d.deckId === deckId);
    if (!target) return;

    setActionMessage(null);
    setRestoringDeckId(deckId);
    isSubmittingRef.current = true;

    try {
      await restoreDeckMutation.mutateAsync({
        version: target.version ?? 0,
        action: 'restore',
      });
      setActionMessage(`Đã khôi phục bộ "${target.title}".`);
      void refetchMyDecks();
    } catch (err) {
      setActionMessage(formatVocabularyError(err));
    } finally {
      isSubmittingRef.current = false;
      setRestoringDeckId(null);
    }
  };

  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          <Text variant="h1">Học từ vựng</Text>
          <Text variant="body" tone="muted">
            Chọn bộ từ vựng để ôn tập theo phương pháp lặp lại ngắt quãng SM-2.
          </Text>

          <View style={styles.segmentRow}>
            <Chip
              label="Thư viện"
              selected={segment === 'library'}
              onPress={() => setSegment('library')}
              accessibilityLabel="Thư viện bộ từ công khai"
            />
            <Chip
              label="Bộ của tôi"
              selected={segment === 'mine'}
              onPress={() => setSegment('mine')}
              accessibilityLabel="Bộ từ của tôi"
            />
          </View>

          {segment === 'library' ? (
            <>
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
            </>
          ) : (
            <View style={styles.mineSection}>
              <View style={styles.mineHeaderRow}>
                <View style={styles.statusRow}>
                  <Chip
                    label="Đang dùng"
                    selected={myStatus === 'ACTIVE'}
                    onPress={() => setMyStatus('ACTIVE')}
                    accessibilityLabel="Lọc bộ từ đang dùng"
                  />
                  <Chip
                    label="Lưu trữ"
                    selected={myStatus === 'ARCHIVED'}
                    onPress={() => setMyStatus('ARCHIVED')}
                    accessibilityLabel="Lọc bộ từ lưu trữ"
                  />
                  <Chip
                    label="Thùng rác"
                    selected={myStatus === 'DELETED'}
                    onPress={() => setMyStatus('DELETED')}
                    accessibilityLabel="Lọc bộ từ trong thùng rác"
                  />
                </View>

                <Button
                  label={showCreateForm ? 'Đóng' : 'Tạo bộ mới'}
                  onPress={() => {
                    setFormError(null);
                    setShowCreateForm((prev) => !prev);
                  }}
                  variant="primary"
                  accessibilityLabel="Tạo bộ từ mới"
                />
              </View>

              {showCreateForm ? (
                <LipSurface style={styles.formSurface}>
                  <Text variant="h2">Tạo bộ từ riêng</Text>
                  <DeckFormFields
                    values={formValues}
                    categories={DECK_CATEGORIES}
                    cefrLevels={CEFR_LEVELS}
                    onChange={setFormValues}
                    disabled={createDeckMutation.isPending}
                  />
                  {formError ? (
                    <Text variant="body" tone="danger">
                      {formError}
                    </Text>
                  ) : null}
                  <Button
                    label={
                      createDeckMutation.isPending
                        ? 'Đang tạo...'
                        : 'Lưu bộ từ'
                    }
                    onPress={() => void handleCreateDeck()}
                    disabled={createDeckMutation.isPending}
                    variant="primary"
                    accessibilityLabel="Lưu bộ từ mới"
                  />
                </LipSurface>
              ) : null}

              {actionMessage ? (
                <Text variant="body" tone="muted">
                  {actionMessage}
                </Text>
              ) : null}

              {isMyLoading ? <Spinner label="Đang tải bộ từ của tôi..." /> : null}

              {isMyError ? (
                <View style={styles.errorBox}>
                  <Text variant="body" tone="danger">
                    {formatVocabularyError(myError)}
                  </Text>
                  <Button
                    label="Thử lại"
                    onPress={() => void refetchMyDecks()}
                    variant="secondary"
                    accessibilityLabel="Thử lại tải bộ từ của tôi"
                  />
                </View>
              ) : null}

              {!isMyLoading && !isMyError && myDecks ? (
                <MyDeckList
                  decks={myDecks}
                  emptyMessage={
                    myStatus === 'DELETED'
                      ? 'Thùng rác trống (bộ đã xóa được giữ tối đa 30 ngày).'
                      : 'Bạn chưa có bộ từ nào ở trạng thái này.'
                  }
                  onSelectDeck={(deckId) =>
                    router.push(`/vocabulary/mine/${deckId}`)
                  }
                  onRestoreDeck={
                    myStatus === 'DELETED'
                      ? (deckId) => void handleRestoreDeck(deckId)
                      : undefined
                  }
                  restoringDeckId={restoringDeckId}
                />
              ) : null}
            </View>
          )}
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
  segmentRow: {
    flexDirection: 'row',
    gap: spacing.sm,
  },
  mineSection: {
    gap: spacing.md,
  },
  mineHeaderRow: {
    gap: spacing.sm,
  },
  statusRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
  formSurface: {
    padding: spacing.lg,
    gap: spacing.md,
  },
  errorBox: {
    gap: spacing.md,
  },
});
