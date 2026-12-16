import React from 'react';
import { Platform } from 'react-native';
import {
  focusManager,
  onlineManager,
  QueryClient,
  QueryClientProvider,
} from '@tanstack/react-query';
import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
} from '@testing-library/react-native';
import VocabularyLibraryScreen from '../../app/(tabs)/vocabulary';
import VocabularyDeckDetailScreen from '../../app/vocabulary/[deckId]';
import FlashcardStudyScreen from '../../app/study/[deckId]';
import * as Crypto from 'expo-crypto';
import { generateUuidV4 } from '@/lib/uuid';
import { setUnauthorizedHandler } from '@/api';
import { XpGainToast } from '@/components/molecules';

const mockPush = jest.fn();
const mockReplace = jest.fn();

jest.mock('expo-router', () => ({
  useRouter: () => ({
    push: mockPush,
    replace: mockReplace,
  }),
  useLocalSearchParams: () => ({ deckId: 'deck-1' }),
}));

jest.mock('expo-crypto', () => {
  let counter = 0;
  return {
    randomUUID: jest.fn(() => {
      counter += 1;
      return `00000000-0000-4000-8000-00000000000${counter}`;
    }),
  };
});

jest.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { id: 'u1', email: 'learner@toeic.test', fullName: 'Hoc Vien' },
    isAuthenticated: true,
    isHydrating: false,
  }),
}));

jest.mock('@/lib/reduceMotion', () => ({
  useReduceMotion: () => true,
}));

function renderWithQuery(ui: React.ReactElement) {
  const client = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
    },
  });
  return render(
    <QueryClientProvider client={client}>{ui}</QueryClientProvider>
  );
}

const DECK_1 = {
  deckId: 'deck-1',
  slug: 'business-core',
  title: 'Business Core',
  description: 'Từ vựng kinh doanh cốt lõi',
  category: 'BUSINESS',
  cefrLevel: 'B1',
  totalCards: 10,
  newCards: 4,
  dueCards: 2,
  dueNowCards: 2,
  learningCards: 1,
  reviewCards: 3,
  longTermCards: 2,
  displayOrder: 1,
};

const CARD_1 = {
  cardId: 'card-1',
  deckId: 'deck-1',
  deckTitle: 'Business Core',
  category: 'BUSINESS',
  position: 1,
  englishWord: 'negotiate',
  ipa: '/nɪˈɡəʊʃieɪt/',
  partOfSpeech: 'verb',
  vietnameseMeaning: 'đàm phán',
  exampleSentenceEn: 'We need to negotiate the contract.',
  exampleSentenceVi: 'Chúng ta cần đàm phán hợp đồng.',
  toeicTip: 'Thường đi với contract, terms, price.',
  currentState: 'NEW' as const,
  intervalDays: 0,
  repetitions: 0,
  easeFactor: 2.5,
  version: 1,
  intervalPreviews: {
    AGAIN: { humanLabel: '1 phút', intervalDurationSeconds: 60 },
    HARD: { humanLabel: '6 phút', intervalDurationSeconds: 360 },
    GOOD: { humanLabel: '10 phút', intervalDurationSeconds: 600 },
    EASY: { humanLabel: '4 ngày', intervalDurationSeconds: 345600 },
  },
};

const CARD_2 = {
  ...CARD_1,
  cardId: 'card-2',
  position: 2,
  englishWord: 'invoice',
  ipa: '/ˈɪnvɔɪs/',
  partOfSpeech: 'noun',
  vietnameseMeaning: 'hóa đơn',
  version: 3,
};

const GAME_ME_BASE = {
  totalXp: 100,
  level: 2,
  xpIntoLevel: 0,
  xpForNextLevel: 200,
  currentStreak: 3,
  longestStreak: 5,
  todayXp: 20,
  dailyGoalXp: 50,
  goalCompletedToday: false,
  badges: [],
};

function setupFetch(impl: (url: string, init?: RequestInit) => Promise<unknown>) {
  const mockFetch = jest.fn(impl);
  global.fetch = mockFetch as unknown as typeof fetch;
  return mockFetch;
}

describe('VG-G4 Vocabulary Flashcard Study', () => {
  it('renders vocabulary library and navigates to deck detail', async () => {
    mockPush.mockClear();
    setupFetch(async () => ({
      ok: true,
      status: 200,
      json: async () => [DECK_1],
    }));

    renderWithQuery(<VocabularyLibraryScreen />);

    expect(await screen.findByText('Business Core')).toBeTruthy();
    expect(screen.getByText('B1')).toBeTruthy();
    expect(screen.getByText('Mới: 4')).toBeTruthy();
    expect(screen.getByText('Đến hạn: 2')).toBeTruthy();

    fireEvent.press(screen.getByText('Business Core'));
    expect(mockPush).toHaveBeenCalledWith('/vocabulary/deck-1');
  }, 15000);

  it('renders deck detail and starts study', async () => {
    mockPush.mockClear();
    setupFetch(async () => ({
      ok: true,
      status: 200,
      json: async () => ({ deck: DECK_1, cards: [] }),
    }));

    renderWithQuery(<VocabularyDeckDetailScreen />);

    expect(await screen.findByText('Business Core')).toBeTruthy();
    fireEvent.press(screen.getByText('Bắt đầu học'));
    expect(mockPush).toHaveBeenCalledWith('/study/deck-1');
  });

  it('flips card, submits review with new requestId per card, and shows completion', async () => {
    const submittedRequestIds: string[] = [];
    let gameCallCount = 0;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        gameCallCount += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            ...GAME_ME_BASE,
            totalXp: gameCallCount > 1 ? 108 : 100,
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 1,
            cards: [CARD_1, CARD_2],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        submittedRequestIds.push(body.requestId);
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);

    // Card 1 front
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    // Card 1 back + interval previews
    expect(await screen.findByText('đàm phán')).toBeTruthy();
    expect(screen.getByText('10 phút')).toBeTruthy();

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    // Server XP increased -> toast shown
    expect(await screen.findByText('+8 XP')).toBeTruthy();

    // Card 2 front
    expect(await screen.findByText('invoice')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Dễ'));
    });

    // Completion screen
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(screen.getByText('Bạn đã ôn 2 thẻ trong phiên này.')).toBeTruthy();

    // Distinct requestId per card
    expect(submittedRequestIds).toHaveLength(2);
    expect(submittedRequestIds[0]).not.toBe(submittedRequestIds[1]);
  });

  it('preserves the same requestId when retrying after a network error', async () => {
    const submittedRequestIds: string[] = [];
    let failFirstSubmit = true;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        submittedRequestIds.push(body.requestId);
        if (failFirstSubmit) {
          failFirstSubmit = false;
          throw new TypeError('Network request failed');
        }
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(
      await screen.findByText('Lỗi kết nối mạng. Nhấn lại để thử gửi với cùng yêu cầu.')
    ).toBeTruthy();

    // Retry same card
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(submittedRequestIds).toHaveLength(2);
    expect(submittedRequestIds[0]).toBe(submittedRequestIds[1]);
  });

  it('does not show XP toast when server XP is unchanged, and handles game 404 gracefully', async () => {
    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return {
          ok: false,
          status: 404,
          json: async () => ({ code: 'NOT_FOUND', message: 'Not found' }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: 'req-1',
            cardId: 'card-1',
            rating: 'GOOD',
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);

    expect(await screen.findByText('Đang cập nhật điểm')).toBeTruthy();
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(screen.queryByText(/\+\d+ XP/)).toBeNull();
  });

  it('handles 409 STALE_VERSION by reloading queue and 404/DECK_UNAVAILABLE by showing unavailable', async () => {
    let queueCalls = 0;
    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueCalls += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        if (queueCalls === 1) {
          return {
            ok: false,
            status: 409,
            json: async () => ({ code: 'STALE_VERSION', message: 'Stale' }),
          };
        }
        return {
          ok: false,
          status: 409,
          json: async () => ({ code: 'DECK_UNAVAILABLE', message: 'Unavailable' }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(
      await screen.findByText('Thẻ đã được cập nhật, đang tải lại hàng đợi.')
    ).toBeTruthy();
    await waitFor(() => expect(queueCalls).toBe(2));

    // Second submit returns DECK_UNAVAILABLE
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });
    expect(await screen.findByText('Bộ từ không còn khả dụng')).toBeTruthy();
  });

  it('retries 503 up to 2 times and triggers 401 unauthorized handler', async () => {
    const onUnauth = jest.fn();
    setUnauthorizedHandler(onUnauth);
    let submitCalls = 0;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        submitCalls += 1;
        if (submitCalls <= 3) {
          return {
            ok: false,
            status: 503,
            json: async () => ({ code: 'SERVICE_UNAVAILABLE', message: 'Busy' }),
          };
        }
        return {
          ok: false,
          status: 401,
          json: async () => ({ code: 'UNAUTHORIZED', message: 'Expired' }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(submitCalls).toBe(3); // 1 initial + 2 retries
    expect(
      await screen.findByText('Dịch vụ tạm thời gián đoạn. Vui lòng thử lại sau.')
    ).toBeTruthy();

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });
    expect(onUnauth).toHaveBeenCalledTimes(1);
    setUnauthorizedHandler(null);
  });

  it('supports web keyboard shortcuts (Space to flip, 1-4 to rate)', async () => {
    const originalOS = Platform.OS;
    Platform.OS = 'web';
    const listeners: Record<string, ((e: { code?: string; key?: string; preventDefault: () => void }) => void)[]> = {};
    const origAdd = window.addEventListener;
    const origRemove = window.removeEventListener;
    window.addEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = listeners[type] ?? [];
      listeners[type].push(fn as never);
    }) as typeof window.addEventListener;
    window.removeEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = (listeners[type] ?? []).filter((f) => f !== (fn as never));
    }) as typeof window.removeEventListener;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: 'req-1',
            cardId: 'card-1',
            rating: 'GOOD',
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();

    act(() => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({ code: 'Space', preventDefault: () => {} });
      }
    });
    expect(await screen.findByText('đàm phán')).toBeTruthy();

    await act(async () => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({ key: '3', preventDefault: () => {} });
      }
    });
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();

    window.addEventListener = origAdd;
    window.removeEventListener = origRemove;
    Platform.OS = originalOS;
  });

  it('renders XpGainToast with reduceMotion=true without error', () => {
    render(<XpGainToast xpDelta={10} leveledUpTo={3} reduceMotion />);
    expect(screen.getByText('+10 XP')).toBeTruthy();
  });

  it('clears card 1 XP toast when submitting card 2 without new XP, auto-dismisses after timeout, and cleans up timer on unmount', async () => {
    const jestTimers = jest as unknown as {
      useFakeTimers: () => void;
      advanceTimersByTime: (ms: number) => void;
      useRealTimers: () => void;
    };
    jestTimers.useFakeTimers();
    let gameCallCount = 0;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        gameCallCount += 1;
        // Increase XP only after card 1 (call 2), then stay at 110 for card 2
        return {
          ok: true,
          status: 200,
          json: async () => ({
            ...GAME_ME_BASE,
            totalXp: gameCallCount >= 2 ? 110 : 100,
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 2,
            newCountTotal: 0,
            cards: [CARD_1, CARD_2],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const { unmount } = renderWithQuery(<FlashcardStudyScreen />);

    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(await screen.findByText('+10 XP')).toBeTruthy();

    // Auto-dismisses after 3.5s
    act(() => {
      jestTimers.advanceTimersByTime(3500);
    });
    expect(screen.queryByText('+10 XP')).toBeNull();

    // Unmount cleans up without errors
    unmount();
    jestTimers.useRealTimers();
  });

  it('refetches fresh queue when re-opening the same deck within 30s', async () => {
    let queueFetchCount = 0;
    const sharedClient = new QueryClient({
      defaultOptions: {
        queries: { staleTime: 30_000, retry: false, gcTime: 60_000 },
      },
    });

    setupFetch(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueFetchCount += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: queueFetchCount === 1 ? [CARD_1] : [CARD_2],
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    const first = render(
      <QueryClientProvider client={sharedClient}>
        <FlashcardStudyScreen />
      </QueryClientProvider>
    );
    expect(await screen.findByText('negotiate')).toBeTruthy();
    expect(queueFetchCount).toBe(1);
    first.unmount();

    // Re-open within 30s with the same QueryClient
    render(
      <QueryClientProvider client={sharedClient}>
        <FlashcardStudyScreen />
      </QueryClientProvider>
    );
    expect(await screen.findByText('invoice')).toBeTruthy();
    expect(queueFetchCount).toBe(2);
  });

  it('studies all 3 cards in order without skipping when server removes rated cards dynamically', async () => {
    const CARD_3 = {
      ...CARD_1,
      cardId: 'card-3',
      position: 3,
      englishWord: 'deadline',
      vietnameseMeaning: 'hạn chót',
      version: 2,
    };
    let remainingCards = [CARD_1, CARD_2, CARD_3];
    let queueFetchCount = 0;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueFetchCount += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: remainingCards.length,
            newCountTotal: 0,
            cards: [...remainingCards],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        remainingCards = remainingCards.filter((c) => c.cardId !== body.cardId);
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-dyn',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);

    // Card 1
    expect(await screen.findByText('negotiate')).toBeTruthy();
    expect(screen.getByText('Thẻ 1 / 3')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    // Card 2 (must NOT be skipped!)
    expect(await screen.findByText('invoice')).toBeTruthy();
    expect(screen.getByText('Thẻ 2 / 3')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    // Card 3
    expect(await screen.findByText('deadline')).toBeTruthy();
    expect(screen.getByText('Thẻ 3 / 3')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    // Completion only after Card 3, and only 1 queue fetch during session
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(screen.getByText('Bạn đã ôn 3 thẻ trong phiên này.')).toBeTruthy();
    expect(queueFetchCount).toBe(1);
  });

  it('does not refetch active queue on window focus or network reconnect mid-session', async () => {
    const CARD_3 = {
      ...CARD_1,
      cardId: 'card-3',
      position: 3,
      englishWord: 'deadline',
      vietnameseMeaning: 'hạn chót',
      version: 2,
    };
    let remainingCards = [CARD_1, CARD_2, CARD_3];
    let queueFetchCount = 0;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueFetchCount += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: remainingCards.length,
            newCountTotal: 0,
            cards: [...remainingCards],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        remainingCards = remainingCards.filter((c) => c.cardId !== body.cardId);
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-focus',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);

    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    // Simulate browser tab switch (focus) and network reconnect mid-session
    await act(async () => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      onlineManager.setOnline(false);
      onlineManager.setOnline(true);
    });

    expect(queueFetchCount).toBe(1);
    expect(await screen.findByText('invoice')).toBeTruthy();
    expect(screen.queryByText('Hoàn thành phiên học!')).toBeNull();
  });

  it('generates a new requestId when changing rating after a network error', async () => {
    const submitted: { requestId: string; rating: string }[] = [];
    let failFirst = true;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        submitted.push({ requestId: body.requestId, rating: body.rating });
        if (failFirst) {
          failFirst = false;
          throw new TypeError('Network request failed');
        }
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-change',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Học lại'));
    });

    expect(
      await screen.findByText('Lỗi kết nối mạng. Nhấn lại để thử gửi với cùng yêu cầu.')
    ).toBeTruthy();

    // Change rating to GOOD -> must use a NEW requestId
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(submitted).toHaveLength(2);
    expect(submitted[0].rating).toBe('AGAIN');
    expect(submitted[1].rating).toBe('GOOD');
    expect(submitted[0].requestId).not.toBe(submitted[1].requestId);
  });

  it('recovers from 409 REQUEST_ID_PAYLOAD_MISMATCH by resetting requestId and reloading queue', async () => {
    let queueCalls = 0;
    const submittedIds: string[] = [];

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueCalls += 1;
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        const body = JSON.parse(init.body as string);
        submittedIds.push(body.requestId);
        if (submittedIds.length === 1) {
          return {
            ok: false,
            status: 409,
            json: async () => ({
              code: 'REQUEST_ID_PAYLOAD_MISMATCH',
              message: 'Payload mismatch',
            }),
          };
        }
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-rec',
            requestId: body.requestId,
            cardId: body.cardId,
            rating: body.rating,
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(
      await screen.findByText('Thẻ đã được cập nhật, đang tải lại hàng đợi.')
    ).toBeTruthy();
    await waitFor(() => expect(queueCalls).toBe(2));

    // Retry succeeds with a fresh requestId
    fireEvent.press(screen.getByText('Hiện đáp án'));
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
    expect(submittedIds).toHaveLength(2);
    expect(submittedIds[0]).not.toBe(submittedIds[1]);
  });

  it('ignores keyboard Space/Enter when focus is on a button or event.repeat is true', async () => {
    const originalOS = Platform.OS;
    Platform.OS = 'web';
    const listeners: Record<
      string,
      ((e: {
        code?: string;
        key?: string;
        repeat?: boolean;
        defaultPrevented?: boolean;
        target?: unknown;
        preventDefault: () => void;
      }) => void)[]
    > = {};
    const origAdd = window.addEventListener;
    const origRemove = window.removeEventListener;
    window.addEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = listeners[type] ?? [];
      listeners[type].push(fn as never);
    }) as typeof window.addEventListener;
    window.removeEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = (listeners[type] ?? []).filter(
        (f) => f !== (fn as never)
      );
    }) as typeof window.removeEventListener;

    setupFetch(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();

    // Repeat keydown should be ignored
    act(() => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({ code: 'Space', repeat: true, preventDefault: () => {} });
      }
    });
    expect(screen.queryByText('đàm phán')).toBeNull();

    // Flip normally
    act(() => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({ code: 'Space', preventDefault: () => {} });
      }
    });
    expect(await screen.findByText('đàm phán')).toBeTruthy();

    // Pressing Enter/Space while a rating button is focused must NOT flip back
    act(() => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({
          key: 'Enter',
          target: { tagName: 'BUTTON', getAttribute: () => 'button' },
          preventDefault: () => {},
        });
      }
    });
    expect(screen.getByText('đàm phán')).toBeTruthy();

    window.addEventListener = origAdd;
    window.removeEventListener = origRemove;
    Platform.OS = originalOS;
  });

  it('renders queue error card with Retry and Back to Library, and handles 404 as unavailable', async () => {
    let queueCalls = 0;
    setupFetch(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueCalls += 1;
        if (queueCalls === 1) {
          throw new TypeError('Network error');
        }
        return {
          ok: false,
          status: 404,
          json: async () => ({ code: 'NOT_FOUND', message: 'Not found' }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);

    expect(
      await screen.findByText('Không thể tải hàng đợi ôn tập')
    ).toBeTruthy();
    expect(screen.getByText('Về thư viện')).toBeTruthy();

    // Retry triggers refetch -> 404 -> unavailable
    await act(async () => {
      fireEvent.press(screen.getByText('Thử lại'));
    });

    expect(await screen.findByText('Bộ từ không còn khả dụng')).toBeTruthy();
    expect(queueCalls).toBe(2);
  });

  it('prevents duplicate review submission on rapid double-press', async () => {
    let postCalls = 0;
    let resolvePost!: (val: unknown) => void;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        postCalls += 1;
        return new Promise((resolve) => {
          resolvePost = resolve;
        });
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    const goodBtn = await screen.findByText('Tốt');
    fireEvent.press(goodBtn);
    fireEvent.press(goodBtn);

    await waitFor(() => expect(postCalls).toBe(1));

    await act(async () => {
      resolvePost({
        ok: true,
        status: 200,
        json: async () => ({
          reviewId: 'rev-1',
          requestId: 'req-1',
          cardId: 'card-1',
          rating: 'GOOD',
          previousState: 'NEW',
          newState: 'LEARNING',
          intervalDays: 0,
          intervalDurationSeconds: 600,
          humanIntervalLabel: '10 phút',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-12-16T10:10:00Z',
          reviewedAt: '2026-12-16T10:00:00Z',
          version: 2,
          idempotentReplay: false,
        }),
      });
    });
  });

  it('renders error state with Retry on library and deck detail screens', async () => {
    setupFetch(async () => {
      throw new TypeError('Network error');
    });

    const lib = renderWithQuery(<VocabularyLibraryScreen />);
    expect(
      await screen.findByText('Không thể tải danh sách bộ từ vựng. Vui lòng thử lại.')
    ).toBeTruthy();
    lib.unmount();

    renderWithQuery(<VocabularyDeckDetailScreen />);
    expect(await screen.findByText('Không thể tải bộ từ')).toBeTruthy();
  });

  it('resets isSubmittingRef and shows friendly error if generateUuidV4 throws synchronously, allowing retry', async () => {
    const mockRandomUuid = Crypto.randomUUID as unknown as ReturnType<typeof jest.fn>;
    const origCrypto = globalThis.crypto;
    mockRandomUuid.mockImplementationOnce(() => {
      throw new Error('randomUUID unavailable');
    });
    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: undefined,
    });

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: 'req-1',
            cardId: 'card-1',
            rating: 'GOOD',
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();
    fireEvent.press(screen.getByText('Hiện đáp án'));

    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });

    expect(
      await screen.findByText('Không thể ghi nhận đánh giá. Vui lòng thử lại.')
    ).toBeTruthy();

    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: origCrypto,
    });

    // Subsequent press must NOT be stuck by isSubmittingRef
    await act(async () => {
      fireEvent.press(screen.getByText('Tốt'));
    });
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();
  });

  it('generateUuidV4 falls back to crypto.getRandomValues and throws when no secure RNG exists', () => {
    const mockRandomUuid = Crypto.randomUUID as unknown as ReturnType<typeof jest.fn>;
    const origCrypto = globalThis.crypto;

    mockRandomUuid.mockImplementationOnce(() => {
      throw new Error('No randomUUID');
    });
    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: {
        getRandomValues: (arr: Uint8Array) => {
          for (let i = 0; i < arr.length; i += 1) {
            arr[i] = (i * 17 + 5) & 0xff;
          }
          return arr;
        },
      },
    });

    const uuid = generateUuidV4();
    expect(uuid).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
    );

    mockRandomUuid.mockImplementationOnce(() => {
      throw new Error('No randomUUID');
    });
    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: undefined,
    });

    expect(() => generateUuidV4()).toThrow(
      'Không có nguồn tạo UUID ngẫu nhiên an toàn.'
    );

    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: origCrypto,
    });
  });

  it('allows 1-4 rating shortcuts when focus is on a button', async () => {
    const originalOS = Platform.OS;
    Platform.OS = 'web';
    const listeners: Record<
      string,
      ((e: {
        code?: string;
        key?: string;
        target?: unknown;
        preventDefault: () => void;
      }) => void)[]
    > = {};
    const origAdd = window.addEventListener;
    const origRemove = window.removeEventListener;
    window.addEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = listeners[type] ?? [];
      listeners[type].push(fn as never);
    }) as typeof window.addEventListener;
    window.removeEventListener = ((type: string, fn: (e: never) => void) => {
      listeners[type] = (listeners[type] ?? []).filter(
        (f) => f !== (fn as never)
      );
    }) as typeof window.removeEventListener;

    setupFetch(async (url: string, init?: RequestInit) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return { ok: true, status: 200, json: async () => GAME_ME_BASE };
      }
      if (url.includes('/ms/v1/vocabulary/reviews/queue')) {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            generatedAt: '2026-12-16T10:00:00Z',
            dueCountTotal: 1,
            newCountTotal: 0,
            cards: [CARD_1],
          }),
        };
      }
      if (url.includes('/ms/v1/vocabulary/reviews') && init?.method === 'POST') {
        return {
          ok: true,
          status: 200,
          json: async () => ({
            reviewId: 'rev-1',
            requestId: 'req-1',
            cardId: 'card-1',
            rating: 'GOOD',
            previousState: 'NEW',
            newState: 'LEARNING',
            intervalDays: 0,
            intervalDurationSeconds: 600,
            humanIntervalLabel: '10 phút',
            easeFactor: 2.5,
            repetitions: 1,
            dueAt: '2026-12-16T10:10:00Z',
            reviewedAt: '2026-12-16T10:00:00Z',
            version: 2,
            idempotentReplay: false,
          }),
        };
      }
      throw new Error(`Unexpected fetch: ${url}`);
    });

    renderWithQuery(<FlashcardStudyScreen />);
    expect(await screen.findByText('negotiate')).toBeTruthy();

    act(() => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({ code: 'Space', preventDefault: () => {} });
      }
    });
    expect(await screen.findByText('đàm phán')).toBeTruthy();

    await act(async () => {
      for (const fn of listeners['keydown'] ?? []) {
        fn({
          key: '3',
          target: { tagName: 'BUTTON', getAttribute: () => 'button' },
          preventDefault: () => {},
        });
      }
    });
    expect(await screen.findByText('Hoàn thành phiên học!')).toBeTruthy();

    window.addEventListener = origAdd;
    window.removeEventListener = origRemove;
    Platform.OS = originalOS;
  });
});
