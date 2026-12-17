import React, { useEffect, useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useLocalSearchParams, useRouter } from 'expo-router';
import {
  Badge,
  Button,
  Chip,
  LipSurface,
  Spinner,
  Text,
} from '@/components/atoms';
import {
  CardFormFields,
  CardFormValues,
  DeckFormFields,
  DeckFormValues,
} from '@/components/molecules';
import { CardEditorItem, CardEditorList } from '@/components/organisms';
import { useDeckDetail } from '@/features/vocabulary/useDeckDetail';
import {
  useCreateCard,
  useDeleteCard,
  useDeleteDeck,
  useReorderCards,
  useRestoreCard,
  useTransitionDeck,
  useUpdateCard,
  useUpdateDeck,
} from '@/features/vocabulary/useMyDeckMutations';
import {
  CARD_FIELD_LIMITS,
  CEFR_LEVELS,
  DECK_CATEGORIES,
  DECK_FIELD_LIMITS,
  formatVocabularyError,
  validatePlainText,
} from '@/features/vocabulary/validation';
import { colors, spacing } from '@/theme';

const EMPTY_CARD_FORM: CardFormValues = {
  englishWord: '',
  ipa: '',
  partOfSpeech: '',
  vietnameseMeaning: '',
  exampleSentenceEn: '',
  exampleSentenceVi: '',
  toeicTip: '',
};

export default function MyDeckDetailScreen() {
  const { deckId } = useLocalSearchParams<{ deckId: string }>();
  const router = useRouter();
  const resolvedDeckId = Array.isArray(deckId) ? deckId[0] : (deckId ?? '');

  const [includeDeleted, setIncludeDeleted] = useState(false);
  const { data, isLoading, isError, error, refetch } = useDeckDetail(
    resolvedDeckId,
    includeDeleted
  );

  const [showDeckEdit, setShowDeckEdit] = useState(false);
  const [deckForm, setDeckForm] = useState<DeckFormValues>({
    title: '',
    description: '',
    category: 'BUSINESS',
    cefrLevel: 'B1',
  });
  const syncedDeckKeyRef = useRef<string | null>(null);

  const [showDeleteConfirm, setShowDeleteConfirm] = useState(false);
  const [showCardForm, setShowCardForm] = useState(false);
  const [editingCard, setEditingCard] = useState<CardEditorItem | null>(null);
  const [cardForm, setCardForm] = useState<CardFormValues>(EMPTY_CARD_FORM);
  const [busyCardId, setBusyCardId] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<{
    tone: 'danger' | 'muted';
    text: string;
  } | null>(null);

  const isSubmittingRef = useRef(false);

  const updateDeckMutation = useUpdateDeck(resolvedDeckId);
  const transitionDeckMutation = useTransitionDeck(resolvedDeckId);
  const deleteDeckMutation = useDeleteDeck();
  const createCardMutation = useCreateCard(resolvedDeckId);
  const updateCardMutation = useUpdateCard(resolvedDeckId);
  const deleteCardMutation = useDeleteCard(resolvedDeckId);
  const restoreCardMutation = useRestoreCard(resolvedDeckId);
  const reorderMutation = useReorderCards(resolvedDeckId);

  useEffect(() => {
    if (!data?.deck) return;
    const key = `${data.deck.deckId}:${data.deck.version ?? 0}`;
    if (syncedDeckKeyRef.current !== key) {
      syncedDeckKeyRef.current = key;
      setDeckForm({
        title: data.deck.title,
        description: data.deck.description ?? '',
        category: data.deck.category,
        cefrLevel: data.deck.cefrLevel,
      });
    }
  }, [data?.deck]);

  const validateDeckForm = (): string | null => {
    return (
      validatePlainText(
        deckForm.title,
        'Tên bộ từ',
        DECK_FIELD_LIMITS.title,
        true
      ) ??
      validatePlainText(
        deckForm.description,
        'Mô tả',
        DECK_FIELD_LIMITS.description,
        false
      )
    );
  };

  const validateCardForm = (): string | null => {
    return (
      validatePlainText(
        cardForm.englishWord,
        'Từ tiếng Anh',
        CARD_FIELD_LIMITS.englishWord,
        true
      ) ??
      validatePlainText(
        cardForm.vietnameseMeaning,
        'Nghĩa tiếng Việt',
        CARD_FIELD_LIMITS.vietnameseMeaning,
        true
      ) ??
      validatePlainText(cardForm.ipa, 'Phiên âm IPA', CARD_FIELD_LIMITS.ipa, false) ??
      validatePlainText(
        cardForm.partOfSpeech,
        'Từ loại',
        CARD_FIELD_LIMITS.partOfSpeech,
        false
      ) ??
      validatePlainText(
        cardForm.exampleSentenceEn,
        'Ví dụ tiếng Anh',
        CARD_FIELD_LIMITS.exampleSentenceEn,
        false
      ) ??
      validatePlainText(
        cardForm.exampleSentenceVi,
        'Ví dụ tiếng Việt',
        CARD_FIELD_LIMITS.exampleSentenceVi,
        false
      ) ??
      validatePlainText(
        cardForm.toeicTip,
        'Mẹo TOEIC',
        CARD_FIELD_LIMITS.toeicTip,
        false
      )
    );
  };

  const handleSaveDeck = async () => {
    if (!data || isSubmittingRef.current) return;
    const err = validateDeckForm();
    if (err) {
      setFeedback({ tone: 'danger', text: err });
      return;
    }

    setFeedback(null);
    isSubmittingRef.current = true;
    try {
      await updateDeckMutation.mutateAsync({
        version: data.deck.version ?? 0,
        payload: {
          title: deckForm.title.trim(),
          description: deckForm.description.trim(),
          category: deckForm.category,
          cefrLevel: deckForm.cefrLevel,
        },
      });
      setShowDeckEdit(false);
      setFeedback({ tone: 'muted', text: 'Đã cập nhật thông tin bộ từ.' });
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleToggleArchive = async () => {
    if (!data || isSubmittingRef.current) return;
    const action = data.deck.status === 'ARCHIVED' ? 'unarchive' : 'archive';
    setFeedback(null);
    isSubmittingRef.current = true;
    try {
      await transitionDeckMutation.mutateAsync({
        version: data.deck.version ?? 0,
        action,
      });
      setFeedback({
        tone: 'muted',
        text:
          action === 'archive'
            ? 'Đã chuyển bộ từ vào lưu trữ.'
            : 'Đã kích hoạt lại bộ từ.',
      });
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleDeleteDeck = async () => {
    if (!data || isSubmittingRef.current) return;
    setFeedback(null);
    isSubmittingRef.current = true;
    try {
      await deleteDeckMutation.mutateAsync({
        deckId: data.deck.deckId,
        version: data.deck.version ?? 0,
      });
      router.replace('/(tabs)/vocabulary');
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleSaveCard = async () => {
    if (!data || isSubmittingRef.current) return;
    const err = validateCardForm();
    if (err) {
      setFeedback({ tone: 'danger', text: err });
      return;
    }

    setFeedback(null);
    isSubmittingRef.current = true;
    const payload = {
      englishWord: cardForm.englishWord.trim(),
      vietnameseMeaning: cardForm.vietnameseMeaning.trim(),
      ipa: cardForm.ipa.trim() || undefined,
      partOfSpeech: cardForm.partOfSpeech.trim() || undefined,
      exampleSentenceEn: cardForm.exampleSentenceEn.trim() || undefined,
      exampleSentenceVi: cardForm.exampleSentenceVi.trim() || undefined,
      toeicTip: cardForm.toeicTip.trim() || undefined,
    };

    try {
      if (editingCard) {
        const latestCard = data.cards.find(
          (c) => c.cardId === editingCard.cardId
        );
        const contentVersion =
          latestCard?.contentVersion ?? editingCard.contentVersion ?? 1;
        await updateCardMutation.mutateAsync({
          cardId: editingCard.cardId,
          contentVersion,
          payload,
        });
        setFeedback({ tone: 'muted', text: 'Đã cập nhật thẻ từ vựng.' });
      } else {
        await createCardMutation.mutateAsync(payload);
        setFeedback({ tone: 'muted', text: 'Đã thêm thẻ từ vựng mới.' });
      }
      setCardForm(EMPTY_CARD_FORM);
      setEditingCard(null);
      setShowCardForm(false);
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleDeleteCard = async (cardId: string) => {
    if (isSubmittingRef.current) return;
    setFeedback(null);
    setBusyCardId(cardId);
    isSubmittingRef.current = true;
    try {
      await deleteCardMutation.mutateAsync(cardId);
      setFeedback({ tone: 'muted', text: 'Đã xóa thẻ.' });
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
      setBusyCardId(null);
    }
  };

  const handleRestoreCard = async (cardId: string) => {
    if (isSubmittingRef.current) return;
    setFeedback(null);
    setBusyCardId(cardId);
    isSubmittingRef.current = true;
    try {
      await restoreCardMutation.mutateAsync(cardId);
      setFeedback({ tone: 'muted', text: 'Đã khôi phục thẻ.' });
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
      setBusyCardId(null);
    }
  };

  const handleMoveCard = async (cardId: string, offset: -1 | 1) => {
    if (!data || isSubmittingRef.current) return;
    const cardIds = data.cards.filter((card) => !card.deletedAt).map((card) => card.cardId);
    const index = cardIds.indexOf(cardId);
    const destination = index + offset;
    if (index < 0 || destination < 0 || destination >= cardIds.length) return;
    [cardIds[index], cardIds[destination]] = [cardIds[destination], cardIds[index]];
    isSubmittingRef.current = true;
    setFeedback(null);
    try {
      await reorderMutation.mutateAsync(cardIds);
      setFeedback({ tone: 'muted', text: 'Đã cập nhật thứ tự thẻ.' });
    } catch (e) {
      setFeedback({ tone: 'danger', text: formatVocabularyError(e) });
    } finally {
      isSubmittingRef.current = false;
    }
  };

  const handleStudyDeck = () => {
    if (!data) return;
    const activeCardsCount = data.cards.filter((c) => !c.deletedAt).length;
    if (activeCardsCount === 0 && data.deck.totalCards === 0) {
      setFeedback({
        tone: 'danger',
        text: 'Bộ từ chưa có thẻ nào để học. Hãy thêm ít nhất 1 thẻ.',
      });
      return;
    }
    router.push(`/study/${data.deck.deckId}`);
  };

  return (
    <SafeAreaView style={styles.safeArea} edges={['top', 'left', 'right']}>
      <ScrollView
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}
      >
        <View style={styles.inner}>
          {isLoading ? <Spinner label="Đang tải bộ từ của bạn..." /> : null}

          {isError ? (
            <LipSurface style={styles.section}>
              <Text variant="h2">Không thể tải bộ từ</Text>
              <Text variant="body" tone="danger">
                {formatVocabularyError(error)}
              </Text>
              <Button
                label="Thử lại"
                onPress={() => void refetch()}
                variant="secondary"
                accessibilityLabel="Thử lại tải bộ từ"
              />
              <Button
                label="Về Bộ của tôi"
                onPress={() => router.replace('/(tabs)/vocabulary')}
                variant="outline"
                accessibilityLabel="Quay về danh sách bộ từ"
              />
            </LipSurface>
          ) : null}

          {data ? (
            <>
              <LipSurface style={styles.section}>
                <View style={styles.headerRow}>
                  <Text variant="h1" style={styles.title}>
                    {data.deck.title}
                  </Text>
                  <Badge label="Riêng tư" tone="primary" />
                </View>

                {data.deck.description ? (
                  <Text variant="body" tone="muted">
                    {data.deck.description}
                  </Text>
                ) : null}

                <View style={styles.metaRow}>
                  <Badge label={data.deck.category} />
                  <Badge label={data.deck.cefrLevel} tone="levelUp" />
                  <Badge label={`${data.deck.totalCards} thẻ`} />
                  {data.deck.status ? (
                    <Badge label={data.deck.status} tone="success" />
                  ) : null}
                </View>

                {feedback ? (
                  <Text
                    variant="body"
                    tone={feedback.tone === 'danger' ? 'danger' : 'muted'}
                  >
                    {feedback.text}
                  </Text>
                ) : null}

                <View style={styles.actionsRow}>
                  <Button
                    label="HỌC BỘ NÀY"
                    onPress={handleStudyDeck}
                    variant="primary"
                    accessibilityLabel={`Học bộ từ ${data.deck.title}`}
                  />
                  <Button
                    label={showDeckEdit ? 'Đóng sửa bộ' : 'Sửa bộ'}
                    onPress={() => setShowDeckEdit((prev) => !prev)}
                    variant="secondary"
                    accessibilityLabel="Sửa thông tin bộ từ"
                  />
                  <Button
                    label={
                      data.deck.status === 'ARCHIVED' ? 'Bỏ lưu trữ' : 'Lưu trữ'
                    }
                    onPress={() => void handleToggleArchive()}
                    disabled={transitionDeckMutation.isPending}
                    variant="outline"
                    accessibilityLabel="Chuyển trạng thái lưu trữ bộ từ"
                  />
                  <Button
                    label="Xóa bộ"
                    onPress={() => setShowDeleteConfirm((prev) => !prev)}
                    variant="outline"
                    accessibilityLabel="Xóa bộ từ"
                  />
                </View>

                {showDeleteConfirm ? (
                  <View style={styles.confirmBox}>
                    <Text variant="body" tone="danger">
                      Xác nhận chuyển bộ từ vào thùng rác (giữ trong 30 ngày)?
                    </Text>
                    <View style={styles.actionsRow}>
                      <Button
                        label={
                          deleteDeckMutation.isPending
                            ? 'Đang xóa...'
                            : 'Xác nhận xóa'
                        }
                        onPress={() => void handleDeleteDeck()}
                        disabled={deleteDeckMutation.isPending}
                        variant="primary"
                        accessibilityLabel="Xác nhận xóa bộ từ"
                      />
                      <Button
                        label="Hủy"
                        onPress={() => setShowDeleteConfirm(false)}
                        variant="outline"
                        accessibilityLabel="Hủy xóa bộ từ"
                      />
                    </View>
                  </View>
                ) : null}

                {showDeckEdit ? (
                  <View style={styles.editBox}>
                    <DeckFormFields
                      values={deckForm}
                      categories={DECK_CATEGORIES}
                      cefrLevels={CEFR_LEVELS}
                      onChange={setDeckForm}
                      disabled={updateDeckMutation.isPending}
                    />
                    <Button
                      label={
                        updateDeckMutation.isPending
                          ? 'Đang lưu...'
                          : 'Lưu thay đổi bộ'
                      }
                      onPress={() => void handleSaveDeck()}
                      disabled={updateDeckMutation.isPending}
                      variant="primary"
                      accessibilityLabel="Lưu thay đổi bộ từ"
                    />
                  </View>
                ) : null}
              </LipSurface>

              <View style={styles.cardsHeader}>
                <Text variant="h2">Danh sách thẻ ({data.cards.length})</Text>
                <View style={styles.actionsRow}>
                  <Chip
                    label="Hiện thẻ đã xóa"
                    selected={includeDeleted}
                    onPress={() => setIncludeDeleted((prev) => !prev)}
                    accessibilityLabel="Hiện thẻ đã xóa"
                  />
                  <Button
                    label={showCardForm ? 'Đóng form thẻ' : 'Thêm thẻ mới'}
                    onPress={() => {
                      setEditingCard(null);
                      setCardForm(EMPTY_CARD_FORM);
                      setShowCardForm((prev) => !prev);
                    }}
                    variant="primary"
                    accessibilityLabel="Thêm thẻ mới"
                  />
                </View>
              </View>

              {showCardForm ? (
                <LipSurface style={styles.section}>
                  <Text variant="h2">
                    {editingCard ? 'Sửa thẻ từ vựng' : 'Thêm thẻ từ vựng'}
                  </Text>
                  <CardFormFields
                    values={cardForm}
                    onChange={setCardForm}
                    disabled={
                      createCardMutation.isPending ||
                      updateCardMutation.isPending
                    }
                  />
                  <Button
                    label={
                      createCardMutation.isPending ||
                      updateCardMutation.isPending
                        ? 'Đang lưu...'
                        : 'Lưu thẻ'
                    }
                    onPress={() => void handleSaveCard()}
                    disabled={
                      createCardMutation.isPending ||
                      updateCardMutation.isPending
                    }
                    variant="primary"
                    accessibilityLabel="Lưu thẻ từ vựng"
                  />
                </LipSurface>
              ) : null}

              <CardEditorList
                cards={data.cards}
                onEditCard={(card) => {
                  setEditingCard(card);
                  setCardForm({
                    englishWord: card.englishWord,
                    ipa: card.ipa ?? '',
                    partOfSpeech: card.partOfSpeech ?? '',
                    vietnameseMeaning: card.vietnameseMeaning,
                    exampleSentenceEn: card.exampleSentenceEn ?? '',
                    exampleSentenceVi: card.exampleSentenceVi ?? '',
                    toeicTip: card.toeicTip ?? '',
                  });
                  setShowCardForm(true);
                }}
                onDeleteCard={(cardId) => void handleDeleteCard(cardId)}
                onRestoreCard={(cardId) => void handleRestoreCard(cardId)}
                onMoveCard={(cardId, offset) => void handleMoveCard(cardId, offset)}
                isReordering={reorderMutation.isPending}
                busyCardId={busyCardId}
              />
            </>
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
  section: {
    padding: spacing.lg,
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
  metaRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.xs,
  },
  actionsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: spacing.sm,
  },
  confirmBox: {
    gap: spacing.sm,
    paddingTop: spacing.sm,
  },
  editBox: {
    gap: spacing.md,
    paddingTop: spacing.sm,
  },
  cardsHeader: {
    gap: spacing.sm,
  },
});
