import React, { useEffect, useMemo } from 'react';
import { Platform, StyleSheet, View } from 'react-native';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { Button, ProgressBar, Spinner, Text } from '@/components/atoms';
import { RatingOption, RatingValue, XpGainToast } from '@/components/molecules';
import { FlashcardDeck, StudyHeader } from '@/components/organisms';
import { StudyTemplate } from '@/components/templates';
import { useGameMe, isGameUnavailableError } from '@/features/game/useGameMe';
import { useFlashcardStudy } from '@/features/vocabulary/useFlashcardStudy';
import { useReduceMotion } from '@/lib/reduceMotion';
import { borderWidths, colors, radii, shadows, spacing } from '@/theme';

const RATING_LABELS: { rating: RatingValue; label: string; shortcut: string }[] =
  [
    { rating: 'AGAIN', label: 'Học lại', shortcut: '1' },
    { rating: 'HARD', label: 'Khó', shortcut: '2' },
    { rating: 'GOOD', label: 'Tốt', shortcut: '3' },
    { rating: 'EASY', label: 'Dễ', shortcut: '4' },
  ];

export default function FlashcardStudyScreen() {
  const { deckId } = useLocalSearchParams<{ deckId: string }>();
  const resolvedDeckId = Array.isArray(deckId) ? deckId[0] : deckId;
  const router = useRouter();
  const reduceMotion = useReduceMotion();

  const gameQuery = useGameMe(true);
  const study = useFlashcardStudy(resolvedDeckId);

  const ratingOptions: RatingOption[] = useMemo(() => {
    const previews = study.currentCard?.intervalPreviews;
    return RATING_LABELS.map((item) => ({
      rating: item.rating,
      label: item.label,
      shortcut: item.shortcut,
      intervalLabel: previews?.[item.rating]?.humanLabel ?? '',
    }));
  }, [study.currentCard]);

  // Web keyboard shortcuts: Space/Enter to flip, 1-4 to rate
  useEffect(() => {
    if (
      Platform.OS !== 'web' ||
      typeof window === 'undefined' ||
      typeof window.addEventListener !== 'function'
    ) {
      return;
    }

    const isTextInputTarget = (target: EventTarget | null): boolean => {
      if (!target || typeof target !== 'object') return false;
      const el = target as {
        tagName?: string;
        isContentEditable?: boolean;
      };
      if (el.isContentEditable) return true;
      const tag = el.tagName?.toUpperCase();
      return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT';
    };

    const isInteractiveTarget = (target: EventTarget | null): boolean => {
      if (isTextInputTarget(target)) return true;
      if (!target || typeof target !== 'object') return false;
      const el = target as {
        tagName?: string;
        getAttribute?: (name: string) => string | null;
      };
      const tag = el.tagName?.toUpperCase();
      if (tag === 'BUTTON' || tag === 'A') {
        return true;
      }
      return el.getAttribute?.('role') === 'button';
    };

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.repeat) return;
      if (!study.currentCard || study.deckUnavailable) return;

      if (event.code === 'Space' || event.key === 'Enter') {
        if (isInteractiveTarget(event.target)) return;
        event.preventDefault();
        study.flip();
        return;
      }

      if (isTextInputTarget(event.target)) return;
      if (!study.isFlipped || study.isSubmitting || study.queueQuery.isFetching) {
        return;
      }

      const shortcutMap: Record<string, RatingValue> = {
        '1': 'AGAIN',
        '2': 'HARD',
        '3': 'GOOD',
        '4': 'EASY',
      };
      const rating = shortcutMap[event.key];
      if (rating) {
        event.preventDefault();
        void study.rate(rating);
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [study]);

  const gameUnavailable =
    gameQuery.isError && isGameUnavailableError(gameQuery.error);

  const headerNode = gameQuery.data ? (
    <StudyHeader
      displayName="Học viên"
      level={gameQuery.data.level}
      totalXp={gameQuery.data.totalXp}
      xpIntoLevel={gameQuery.data.xpIntoLevel}
      xpForNextLevel={gameQuery.data.xpForNextLevel}
      currentStreak={gameQuery.data.currentStreak}
      longestStreak={gameQuery.data.longestStreak}
    />
  ) : (
    <View style={[styles.fallbackHeader, shadows.subtle]}>
      <Text variant="label">Học viên</Text>
      <Text variant="caption" tone="muted">
        {gameUnavailable ? 'Đang cập nhật điểm' : 'Đang tải điểm...'}
      </Text>
    </View>
  );

  const toastNode =
    study.xpGain && (study.xpGain.xpDelta > 0 || study.xpGain.leveledUpTo) ? (
      <XpGainToast
        xpDelta={study.xpGain.xpDelta}
        leveledUpTo={study.xpGain.leveledUpTo}
        reduceMotion={reduceMotion}
      />
    ) : null;

  const bannerNode = study.statusMessage ? (
    <View style={styles.statusBanner} accessibilityLiveRegion="polite">
      <Text variant="caption">{study.statusMessage}</Text>
    </View>
  ) : null;

  return (
    <StudyTemplate header={headerNode} toast={toastNode} banner={bannerNode}>
      {study.queueQuery.isLoading ? (
        <Spinner label="Đang tải hàng đợi ôn tập..." />
      ) : null}

      {study.deckUnavailable ? (
        <View style={[styles.completionCard, shadows.brutal]}>
          <Text variant="h2">Bộ từ không còn khả dụng</Text>
          <Text variant="body" tone="muted">
            Vui lòng quay lại thư viện để chọn bộ từ khác.
          </Text>
          <Button
            label="Về thư viện"
            onPress={() => router.replace('/(tabs)/vocabulary')}
            variant="primary"
            accessibilityLabel="Về thư viện từ vựng"
          />
        </View>
      ) : null}

      {!study.deckUnavailable && study.queueQuery.isError ? (
        <View style={[styles.completionCard, shadows.brutal]}>
          <Text variant="h2">Không thể tải hàng đợi ôn tập</Text>
          <Text variant="body" tone="muted">
            Dịch vụ tạm thời gián đoạn hoặc mất kết nối. Vui lòng thử lại.
          </Text>
          <Button
            label="Thử lại"
            onPress={() => void study.queueQuery.refetch()}
            variant="primary"
            accessibilityLabel="Thử lại tải hàng đợi ôn tập"
          />
          <Button
            label="Về thư viện"
            onPress={() => router.replace('/(tabs)/vocabulary')}
            variant="outline"
            accessibilityLabel="Về thư viện từ vựng"
          />
        </View>
      ) : null}

      {!study.deckUnavailable && (study.isCompleted || study.isEmptyQueue) ? (
        <View style={[styles.completionCard, shadows.brutal]}>
          <Text variant="h1">Hoàn thành phiên học!</Text>
          <Text variant="body" tone="muted">
            {study.reviewedCount > 0
              ? `Bạn đã ôn ${study.reviewedCount} thẻ trong phiên này.`
              : 'Hiện không có thẻ nào cần ôn trong bộ từ này.'}
          </Text>
          <Button
            label="Về thư viện"
            onPress={() => router.replace('/(tabs)/vocabulary')}
            variant="primary"
            accessibilityLabel="Về thư viện từ vựng"
          />
        </View>
      ) : null}

      {!study.deckUnavailable && study.currentCard ? (
        <View style={styles.studyBody}>
          <View style={styles.progressRow}>
            <Text variant="caption" tone="muted">
              Thẻ {study.currentIndex + 1} / {study.cards.length}
            </Text>
            <ProgressBar
              value={study.currentIndex + 1}
              max={Math.max(1, study.cards.length)}
              accessibilityLabel={`Tiến độ phiên học: thẻ ${study.currentIndex + 1} trên ${study.cards.length}`}
            />
          </View>

          <FlashcardDeck
            englishWord={study.currentCard.englishWord}
            ipa={study.currentCard.ipa}
            partOfSpeech={study.currentCard.partOfSpeech}
            vietnameseMeaning={study.currentCard.vietnameseMeaning}
            exampleSentenceEn={study.currentCard.exampleSentenceEn}
            exampleSentenceVi={study.currentCard.exampleSentenceVi}
            toeicTip={study.currentCard.toeicTip}
            isFlipped={study.isFlipped}
            onFlip={study.flip}
            ratingOptions={ratingOptions}
            onRate={(r) => void study.rate(r)}
            isSubmitting={study.isSubmitting || study.queueQuery.isFetching}
            reduceMotion={reduceMotion}
          />
        </View>
      ) : null}
    </StudyTemplate>
  );
}

const styles = StyleSheet.create({
  fallbackHeader: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.md,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  statusBanner: {
    backgroundColor: colors.warning,
    borderWidth: borderWidths.thin,
    borderColor: colors.border,
    borderRadius: radii.md,
    padding: spacing.sm,
  },
  studyBody: {
    gap: spacing.md,
  },
  progressRow: {
    gap: spacing.xs,
  },
  completionCard: {
    backgroundColor: colors.card,
    borderWidth: borderWidths.base,
    borderColor: colors.border,
    borderRadius: radii.xl,
    padding: spacing.xl,
    gap: spacing.md,
    alignItems: 'center',
  },
});
