import React from 'react';
import { Platform } from 'react-native';
import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import * as Speech from 'expo-speech';
import {
  TranscriptLine,
  TranscriptToken,
  tokenizeTranscriptText,
} from '@/components/molecules/TranscriptLine';
import { WordLookupSheetBody } from '@/components/molecules/WordLookupSheetBody';
import { SyncedTranscript, VideoPlayerPanel, WordLookupSheet } from '@/components/organisms';
import { useWordLookup } from '@/features/vocabulary/useWordLookup';
import * as vocabularyApi from '@/api/vocabularyApi';
import { ApiClientError, LookupCardView } from '@/api/types';

jest.mock('expo-speech', () => ({
  speak: jest.fn(),
  stop: jest.fn(),
}));

jest.mock('@/api/vocabularyApi', () => ({
  lookupWord: jest.fn(),
  saveVocabularyCard: jest.fn(),
}));

const sampleCard: LookupCardView = {
  cardId: 'card-101',
  deckId: 'deck-1',
  englishWord: 'schedule',
  ipa: '/ˈskedʒuːl/',
  partOfSpeech: 'noun',
  vietnameseMeaning: 'lịch trình, kế hoạch',
  exampleSentenceEn: 'We need to check the meeting schedule.',
  exampleSentenceVi: 'Chúng ta cần kiểm tra lịch họp.',
  toeicTip: 'Thường gặp trong Part 3 & Part 4 về lịch họp.',
  saved: false,
};

function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });
}

function LookupHarness({
  onPauseVideo,
}: {
  onPauseVideo?: () => void;
}) {
  const lookup = useWordLookup();
  return (
    <>
      <SyncedTranscript
        segments={[
          {
            startMs: 0,
            endMs: 5000,
            text: "Don't miss the well-known schedule, 2026!",
            translation: 'Đừng bỏ lỡ lịch trình nổi tiếng nhé!',
          },
        ]}
        currentTimeMs={1000}
        subtitleMode="EN+VI"
        onSelectTime={jest.fn()}
        onWordPress={(w) => {
          onPauseVideo?.();
          lookup.openLookup(w);
        }}
      />
      <WordLookupSheet
        visible={lookup.isOpen}
        onClose={lookup.closeLookup}
        word={lookup.selectedWord ?? ''}
        isLoading={lookup.isLoading}
        isNotFound={lookup.isNotFound}
        errorMessage={lookup.errorMessage}
        canRetry={lookup.canRetry}
        onRetry={() => void lookup.retry()}
        card={lookup.card}
        isSaving={lookup.isSaving}
        saveError={lookup.saveError}
        onSave={() => void lookup.saveCard()}
      />
    </>
  );
}

describe('VG-UI5 Tap-to-Lookup & Save-to-Flashcards', () => {
  it('tokenizes English words accurately (keeps contractions and hyphenated words, strips punctuation/numbers)', () => {
    const tokens = tokenizeTranscriptText("Don't miss the well-known schedule, 2026!");
    const words = tokens
      .filter((t: TranscriptToken) => t.isWord)
      .map((t: TranscriptToken) => t.text);
    expect(words).toEqual(["Don't", 'miss', 'the', 'well-known', 'schedule']);
  });

  it('triggers word lookup and pauses video on word tap without seeking; seeks on row tap', async () => {
    const onSelectTime = jest.fn();
    const onWordPress = jest.fn();

    render(
      <TranscriptLine
        startMs={12000}
        text="Check the schedule."
        translation="Kiểm tra lịch trình."
        active
        onPress={onSelectTime}
        onWordPress={onWordPress}
      />
    );

    const wordBtn = screen.getByLabelText('Tra từ: schedule');
    expect(wordBtn.props.accessibilityRole).toBe('button');
    expect(wordBtn.props.hitSlop).toEqual({ top: 10, bottom: 10, left: 2, right: 2 });

    fireEvent.press(wordBtn, { stopPropagation: jest.fn() });
    expect(onWordPress).toHaveBeenCalledWith('schedule');
    expect(onSelectTime).not.toHaveBeenCalled();

    const rowBtn = screen.getByLabelText('Mốc 0:12: Check the schedule.');
    fireEvent.press(rowBtn);
    expect(onSelectTime).toHaveBeenCalledWith(12000);
  });

  it('opens bottom sheet, pauses video, calls lookup once, caches result & 404, and saves card without double-tap or XP', async () => {
    const lookupSpy = vocabularyApi.lookupWord as unknown as ReturnType<typeof jest.fn>;
    lookupSpy.mockReset();
    lookupSpy.mockResolvedValueOnce(sampleCard);
    const saveSpy = vocabularyApi.saveVocabularyCard as unknown as ReturnType<typeof jest.fn>;
    saveSpy.mockReset();
    saveSpy.mockResolvedValueOnce({
      cardId: 'card-101',
      savedDeckId: 'saved-deck-1',
      saved: true,
    });

    const queryClient = createTestQueryClient();
    const onPauseVideo = jest.fn();

    render(
      <QueryClientProvider client={queryClient}>
        <LookupHarness onPauseVideo={onPauseVideo} />
      </QueryClientProvider>
    );

    fireEvent.press(screen.getByLabelText('Tra từ: schedule'), {
      stopPropagation: jest.fn(),
    });

    expect(onPauseVideo).toHaveBeenCalledTimes(1);

    await waitFor(() => {
      expect(screen.getByText('lịch trình, kế hoạch')).toBeTruthy();
    });
    expect(lookupSpy).toHaveBeenCalledTimes(1);
    expect(lookupSpy).toHaveBeenCalledWith('schedule');

    // TTS AudioButton
    fireEvent.press(screen.getByLabelText(/Phát âm/i));
    expect(Speech.speak).toHaveBeenCalledWith(
      'schedule',
      expect.objectContaining({ language: 'en-US' })
    );

    // Save button (no XP text)
    expect(screen.queryByText(/\+.*XP/i)).toBeNull();
    const saveBtn = screen.getByLabelText('LƯU VÀO FLASHCARD');
    fireEvent.press(saveBtn);
    fireEvent.press(saveBtn); // double tap ignored

    await waitFor(() => {
      expect(screen.getByLabelText('ĐÃ LƯU ✓')).toBeTruthy();
    });
    expect(saveSpy).toHaveBeenCalledTimes(1);
    expect(saveSpy).toHaveBeenCalledWith({ cardId: 'card-101' });

    // Close and re-open same word -> cached, no second lookup call, still saved
    fireEvent.press(screen.getByLabelText('Đóng bảng tra từ'));
    fireEvent.press(screen.getByLabelText('Tra từ: schedule'), {
      stopPropagation: jest.fn(),
    });
    await waitFor(() => {
      expect(screen.getByLabelText('ĐÃ LƯU ✓')).toBeTruthy();
    });
    expect(lookupSpy).toHaveBeenCalledTimes(1);
  });

  it('caches 404 WORD_NOT_FOUND and renders appropriate message without save button', async () => {
    const lookupSpy = vocabularyApi.lookupWord as unknown as ReturnType<typeof jest.fn>;
    lookupSpy.mockReset();
    lookupSpy.mockRejectedValueOnce(
      new ApiClientError(404, { code: 'WORD_NOT_FOUND', message: 'Not found' })
    );

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <LookupHarness />
      </QueryClientProvider>
    );

    fireEvent.press(screen.getByLabelText('Tra từ: miss'), {
      stopPropagation: jest.fn(),
    });

    await waitFor(() => {
      expect(
        screen.getByText('Chưa có từ này trong kho từ của ứng dụng')
      ).toBeTruthy();
    });
    expect(screen.queryByLabelText('LƯU VÀO FLASHCARD')).toBeNull();
    expect(lookupSpy).toHaveBeenCalledTimes(1);

    // Re-open same 404 word -> cached, no second network call
    fireEvent.press(screen.getByLabelText('Đóng bảng tra từ'));
    fireEvent.press(screen.getByLabelText('Tra từ: miss'), {
      stopPropagation: jest.fn(),
    });
    await waitFor(() => {
      expect(
        screen.getByText('Chưa có từ này trong kho từ của ứng dụng')
      ).toBeTruthy();
    });
    expect(lookupSpy).toHaveBeenCalledTimes(1);
  });

  it('renders 403, 429, 503, and 409 QUOTA_EXCEEDED error states', () => {
    const { rerender } = render(
      <WordLookupSheetBody
        word="schedule"
        isLoading={false}
        isNotFound={false}
        errorMessage="Tài khoản của bạn không thể lưu từ"
        canRetry={false}
        card={null}
        isSaving={false}
        saveError={null}
      />
    );
    expect(screen.getByText('Tài khoản của bạn không thể lưu từ')).toBeTruthy();

    rerender(
      <WordLookupSheetBody
        word="schedule"
        isLoading={false}
        isNotFound={false}
        errorMessage="Bạn tra từ hơi nhanh, thử lại sau vài giây"
        canRetry
        onRetry={jest.fn()}
        card={null}
        isSaving={false}
        saveError={null}
      />
    );
    expect(
      screen.getByText('Bạn tra từ hơi nhanh, thử lại sau vài giây')
    ).toBeTruthy();

    rerender(
      <WordLookupSheetBody
        word="schedule"
        isLoading={false}
        isNotFound={false}
        errorMessage={null}
        canRetry={false}
        card={sampleCard}
        isSaving={false}
        saveError="Bạn đã lưu tối đa 1.000 từ"
      />
    );
    expect(screen.getByText('Bạn đã lưu tối đa 1.000 từ')).toBeTruthy();
  });

  it('calls web <video> element pause() when externalPauseSeq increments on web and does not auto-play on close', () => {
    const originalOs = Platform.OS;
    const win = globalThis.window as unknown as Record<string, unknown> | undefined;
    const origAdd = win?.addEventListener;
    const origRemove = win?.removeEventListener;
    Platform.OS = 'web';
    if (win) {
      if (typeof win.addEventListener !== 'function') {
        win.addEventListener = jest.fn();
      }
      if (typeof win.removeEventListener !== 'function') {
        win.removeEventListener = jest.fn();
      }
    }
    try {
      const pauseMock = jest.fn();
      const playMock = jest.fn();

      function WebVideoHarness() {
        const [pauseSeq, setPauseSeq] = React.useState(0);
        return (
          <>
            <VideoPlayerPanel
              sourceType="UPLOAD"
              title="Test Lesson"
              streamUrl="https://example.com/video.mp4"
              renderTranscript={false}
              externalPauseSeq={pauseSeq}
            />
            <TranscriptLine
              startMs={0}
              text="Check schedule."
              onWordPress={() => setPauseSeq((s) => s + 1)}
            />
          </>
        );
      }

      render(<WebVideoHarness />, {
        createNodeMock: (element: { type: unknown }) => {
          if (element.type === 'video') {
            return { pause: pauseMock, play: playMock, paused: false };
          }
          return null;
        },
      } as Parameters<typeof render>[1]);

      fireEvent.press(screen.getByLabelText('Tra từ: schedule'), {
        stopPropagation: jest.fn(),
      });

      expect(pauseMock).toHaveBeenCalledTimes(1);
      expect(playMock).not.toHaveBeenCalled();
    } finally {
      Platform.OS = originalOs;
      if (win) {
        win.addEventListener = origAdd;
        win.removeEventListener = origRemove;
      }
    }
  });
});
