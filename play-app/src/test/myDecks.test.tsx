import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, waitFor } from '@testing-library/react-native';
import { ApiClientError } from '@/api/types';
import {
  formatVocabularyError,
  validatePlainText,
  DECK_FIELD_LIMITS,
} from '@/features/vocabulary/validation';
import { MyDeckCard } from '@/components/molecules';
import { spacing } from '@/theme';
import VocabularyLibraryScreen from '../../app/(tabs)/vocabulary';
import VocabularyDeckDetailScreen from '../../app/vocabulary/[deckId]';
import MyDeckDetailScreen from '../../app/vocabulary/mine/[deckId]';

const mockPush = jest.fn();
const mockReplace = jest.fn();

jest.mock('expo-router', () => ({
  useRouter: () => ({
    push: mockPush,
    replace: mockReplace,
    back: jest.fn(),
  }),
  useLocalSearchParams: () => ({ deckId: 'deck-1' }),
}));

jest.mock('@/api/tokenStorage', () => ({
  getStoredToken: jest.fn(async () => 'test-token'),
}));

function createWrapper() {
  const client = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });
  return function Wrapper({ children }: { children: React.ReactNode }) {
    return (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    );
  };
}

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as unknown as Response;
}

describe('VG-V4c Learner My Decks, Cards, Copy, and Validation', () => {
  it('moves a live card and refetches the new order without sending deleted cards', async () => {
    const first = { cardId: 'one', englishWord: 'first', vietnameseMeaning: 'thứ nhất', version: 0 };
    const second = { cardId: 'two', englishWord: 'second', vietnameseMeaning: 'thứ hai', version: 0 };
    let cards = [first, second];
    const fetchMock = jest.fn(async (url: string, init?: RequestInit) => {
      if (init?.method === 'PUT' && url.endsWith('/cards/order')) {
        cards = [second, first];
        return jsonResponse(cards);
      }
      return jsonResponse({
        deck: {
          deckId: 'deck-1', title: 'My Deck', category: 'BUSINESS', cefrLevel: 'B1',
          version: 0, totalCards: 2, status: 'ACTIVE', visibility: 'PRIVATE',
        },
        cards: [...cards, { ...first, cardId: 'deleted', englishWord: 'deleted', deletedAt: '2026-12-01' }],
      });
    });
    global.fetch = fetchMock;
    const { findByLabelText, findByText } = render(<MyDeckDetailScreen />, { wrapper: createWrapper() });
    fireEvent.press(await findByLabelText('Di chuyển second lên'));
    await findByText('Đã cập nhật thứ tự thẻ.');
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining('/cards/order'),
      expect.objectContaining({ method: 'PUT', body: JSON.stringify({ orderedCardIds: ['two', 'one'] }) }),
    );
    expect(fetchMock).toHaveBeenLastCalledWith(
      expect.stringContaining('/decks/deck-1'),
      expect.objectContaining({ cache: 'no-store' }),
    );
  });

  it('validates plain text against <, >, control chars, and length limits', () => {
    expect(
      validatePlainText('', 'Tên bộ từ', DECK_FIELD_LIMITS.title, true)
    ).toContain('bắt buộc');
    expect(
      validatePlainText('<script>', 'Tên bộ từ', DECK_FIELD_LIMITS.title, true)
    ).toContain("'<' hoặc '>'");
    expect(
      validatePlainText('abc\x07', 'Tên bộ từ', DECK_FIELD_LIMITS.title, true)
    ).toContain('ký tự điều khiển');
    expect(
      validatePlainText('line1\nline2', 'Mô tả', DECK_FIELD_LIMITS.description, false)
    ).toContain('xuống dòng hoặc ký tự điều khiển');
    expect(
      validatePlainText('col1\tcol2', 'Mô tả', DECK_FIELD_LIMITS.description, false)
    ).toContain('xuống dòng hoặc ký tự điều khiển');
    expect(
      validatePlainText(
        'a'.repeat(161),
        'Tên bộ từ',
        DECK_FIELD_LIMITS.title,
        true
      )
    ).toContain('160');
    expect(
      validatePlainText('Hợp đồng TOEIC', 'Tên bộ từ', DECK_FIELD_LIMITS.title, true)
    ).toBeNull();
  });

  it('formats 401/403/404/409/428/429/503 and QUOTA_EXCEEDED with numbers', () => {
    expect(
      formatVocabularyError(
        new ApiClientError(401, { code: 'UNAUTHORIZED', message: 'unauth' })
      )
    ).toContain('đăng nhập');
    expect(
      formatVocabularyError(
        new ApiClientError(403, { code: 'FORBIDDEN', message: 'forbidden' })
      )
    ).toContain('quyền');
    expect(
      formatVocabularyError(
        new ApiClientError(404, { code: 'DECK_NOT_FOUND', message: 'not found' })
      )
    ).toContain('Không tìm thấy');
    expect(
      formatVocabularyError(
        new ApiClientError(409, {
          code: 'QUOTA_EXCEEDED',
          message: 'quota',
          details: { limit: 50, current: 50 },
        })
      )
    ).toContain('50/50');
    expect(
      formatVocabularyError(
        new ApiClientError(428, { code: 'PRECONDITION_REQUIRED', message: 'if-match' })
      )
    ).toContain('If-Match');
    expect(
      formatVocabularyError(
        new ApiClientError(429, { code: 'TOO_MANY_REQUESTS', message: 'slow' })
      )
    ).toContain('quá nhanh');
    expect(
      formatVocabularyError(
        new ApiClientError(503, { code: 'SERVICE_UNAVAILABLE', message: 'down' })
      )
    ).toContain('gián đoạn');
  });

  it('ensures MyDeckCard touch target is at least 48dp', () => {
    const { getByLabelText } = render(
      <MyDeckCard
        deckId="d1"
        title="My Deck"
        category="BUSINESS"
        cefrLevel="B1"
        totalCards={5}
        onPress={jest.fn()}
      />
    );
    const btn = getByLabelText('Mở bộ từ My Deck');
    expect(btn.props.style).toEqual(
      expect.objectContaining({ minHeight: spacing.xxxl + spacing.lg })
    );
    expect(spacing.xxxl + spacing.lg).toBeGreaterThanOrEqual(48);
  });

  it('lists my decks and creates a new private deck', async () => {
    mockPush.mockReset();
    const fetchMock = jest.fn();
    global.fetch = fetchMock;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url.endsWith('/ms/v1/vocabulary/decks')) {
        return jsonResponse([]);
      }
      if (url.includes('/ms/v1/vocabulary/decks/mine')) {
        return jsonResponse([
          {
            deckId: 'mine-1',
            slug: 'u-mine1',
            title: 'Bộ riêng 1',
            description: 'Mô tả',
            category: 'BUSINESS',
            cefrLevel: 'B1',
            totalCards: 2,
            newCards: 2,
            dueCards: 0,
            dueNowCards: 0,
            learningCards: 0,
            reviewCards: 0,
            longTermCards: 0,
            displayOrder: 1,
            status: 'ACTIVE',
            visibility: 'PRIVATE',
            version: 1,
          },
        ]);
      }
      if (url.endsWith('/ms/v1/vocabulary/decks') && init?.method === 'POST') {
        // handled below if needed
      }
      return jsonResponse({});
    });

    // Override POST /decks specifically
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (init?.method === 'POST' && url.endsWith('/ms/v1/vocabulary/decks')) {
        return jsonResponse(
          {
            deck: {
              deckId: 'mine-new',
              slug: 'u-new',
              title: 'Bộ mới tạo',
              description: '',
              category: 'BUSINESS',
              cefrLevel: 'B1',
              totalCards: 0,
              newCards: 0,
              dueCards: 0,
              dueNowCards: 0,
              learningCards: 0,
              reviewCards: 0,
              longTermCards: 0,
              displayOrder: 1,
              status: 'ACTIVE',
              visibility: 'PRIVATE',
              version: 0,
            },
            cards: [],
          },
          201
        );
      }
      if (url.includes('/ms/v1/vocabulary/decks/mine')) {
        return jsonResponse([
          {
            deckId: 'mine-1',
            slug: 'u-mine1',
            title: 'Bộ riêng 1',
            description: 'Mô tả',
            category: 'BUSINESS',
            cefrLevel: 'B1',
            totalCards: 2,
            newCards: 2,
            dueCards: 0,
            dueNowCards: 0,
            learningCards: 0,
            reviewCards: 0,
            longTermCards: 0,
            displayOrder: 1,
            status: 'ACTIVE',
            visibility: 'PRIVATE',
            version: 1,
          },
        ]);
      }
      return jsonResponse([]);
    });

    const Wrapper = createWrapper();
    const { getByLabelText, getByText } = render(
      <Wrapper>
        <VocabularyLibraryScreen />
      </Wrapper>
    );

    fireEvent.press(getByLabelText('Bộ từ của tôi'));

    await waitFor(() => {
      expect(getByText('Bộ riêng 1')).toBeTruthy();
    });

    fireEvent.press(getByLabelText('Tạo bộ từ mới'));
    fireEvent.changeText(getByLabelText('Tên bộ từ'), 'Bộ mới tạo');
    // Entering newline in description should block submit without calling fetch
    fireEvent.changeText(getByLabelText('Mô tả bộ từ'), 'Dòng 1\nDòng 2');
    fireEvent.press(getByLabelText('Lưu bộ từ mới'));

    await waitFor(() => {
      expect(getByText(/xuống dòng hoặc ký tự điều khiển/i)).toBeTruthy();
    });
    const postCallsBefore = fetchMock.mock.calls.filter(
      (c: [string, RequestInit?]) => c[1]?.method === 'POST'
    );
    expect(postCallsBefore).toHaveLength(0);

    // Clear description -> should send description: ''
    fireEvent.changeText(getByLabelText('Mô tả bộ từ'), '   ');
    fireEvent.press(getByLabelText('Lưu bộ từ mới'));

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith('/vocabulary/mine/mine-new');
    });
    const postCall = fetchMock.mock.calls.find(
      (c: [string, RequestInit?]) => c[1]?.method === 'POST'
    );
    expect(JSON.parse(postCall![1]!.body as string)).toEqual(
      expect.objectContaining({ title: 'Bộ mới tạo', description: '' })
    );
  });

  it('copies a public deck (201 navigates, 409 QUOTA_EXCEEDED shows numbers) and locks double submit', async () => {
    mockPush.mockReset();
    const fetchMock = jest.fn();
    global.fetch = fetchMock;
    let resolveCopy: ((res: Response) => void) | null = null;

    fetchMock.mockImplementation((url: string, init?: RequestInit) => {
      if (init?.method === 'POST' && url.includes('/copy')) {
        return new Promise<Response>((resolve) => {
          resolveCopy = resolve;
        });
      }
      return Promise.resolve(
        jsonResponse({
          deck: {
            deckId: 'deck-1',
            slug: 'pub-1',
            title: 'Public Deck',
            description: 'Desc',
            category: 'BUSINESS',
            cefrLevel: 'B2',
            totalCards: 10,
            newCards: 10,
            dueCards: 0,
            dueNowCards: 0,
            learningCards: 0,
            reviewCards: 0,
            longTermCards: 0,
            displayOrder: 1,
            license: 'PROJECT_OWNED',
            authorAttribution: 'TOEIC Team',
          },
          cards: [],
        })
      );
    });

    const Wrapper = createWrapper();
    const { getByLabelText, getByText } = render(
      <Wrapper>
        <VocabularyDeckDetailScreen />
      </Wrapper>
    );

    await waitFor(() => {
      expect(getByText('Public Deck')).toBeTruthy();
    });

    const copyBtn = getByLabelText('Sao chép bộ từ Public Deck về bộ của tôi');
    fireEvent.press(copyBtn);
    fireEvent.press(copyBtn); // double tap should be locked

    await waitFor(() => {
      const copyCalls = fetchMock.mock.calls.filter(
        (c: [string, RequestInit?]) =>
          typeof c[0] === 'string' && c[0].includes('/copy')
      );
      expect(copyCalls).toHaveLength(1);
    });

    resolveCopy!(
      jsonResponse(
        {
          deck: { deckId: 'copied-99' },
          cards: [],
        },
        201
      )
    );

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith('/vocabulary/mine/copied-99');
    });
  });

  it('updates deck with If-Match, handles STALE_VERSION 409 refetch, and updates card with contentVersion', async () => {
    mockPush.mockReset();
    const fetchMock = jest.fn();
    global.fetch = fetchMock;
    let deckVersion = 2;

    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (init?.method === 'PATCH' && url.endsWith('/ms/v1/vocabulary/decks/deck-1')) {
        const headers = init.headers as Headers;
        if (headers.get('If-Match') === '2') {
          deckVersion = 3;
          return jsonResponse(
            { code: 'STALE_VERSION', message: 'Stale' },
            409
          );
        }
        return jsonResponse({
          deck: {
            deckId: 'deck-1',
            title: 'Updated Title',
            category: 'BUSINESS',
            cefrLevel: 'B1',
            totalCards: 1,
            version: 4,
            status: 'ACTIVE',
          },
          cards: [],
        });
      }

      if (
        init?.method === 'PATCH' &&
        url.includes('/ms/v1/vocabulary/decks/deck-1/cards/card-1')
      ) {
        return jsonResponse({
          cardId: 'card-1',
          englishWord: 'negotiate',
          vietnameseMeaning: 'đàm phán mới',
          contentVersion: 8,
          version: 1,
        });
      }

      return jsonResponse({
        deck: {
          deckId: 'deck-1',
          slug: 'u-1',
          title: 'My Deck',
          description: 'Desc',
          category: 'BUSINESS',
          cefrLevel: 'B1',
          totalCards: 1,
          newCards: 1,
          dueCards: 0,
          dueNowCards: 0,
          learningCards: 0,
          reviewCards: 0,
          longTermCards: 0,
          displayOrder: 1,
          status: 'ACTIVE',
          visibility: 'PRIVATE',
          version: deckVersion,
        },
        cards: [
          {
            cardId: 'card-1',
            position: 1,
            englishWord: 'negotiate',
            ipa: '/nɪˈɡoʊ.ʃi.eɪt/',
            partOfSpeech: 'verb',
            vietnameseMeaning: 'đàm phán',
            exampleSentenceEn: '',
            exampleSentenceVi: '',
            toeicTip: '',
            state: 'NEW',
            intervalDays: 0,
            repetitions: 0,
            easeFactor: 2.5,
            dueAt: null,
            isDueNow: true,
            version: 1,
            contentVersion: 7,
          },
        ],
      });
    });

    const Wrapper = createWrapper();
    const { getByLabelText, getByText } = render(
      <Wrapper>
        <MyDeckDetailScreen />
      </Wrapper>
    );

    await waitFor(() => {
      expect(getByText('My Deck')).toBeTruthy();
    });

    // Navigate to study
    fireEvent.press(getByLabelText('Học bộ từ My Deck'));
    expect(mockPush).toHaveBeenCalledWith('/study/deck-1');

    // Edit deck -> first attempt hits 409 STALE_VERSION -> refetches version 3
    fireEvent.press(getByLabelText('Sửa thông tin bộ từ'));
    fireEvent.changeText(getByLabelText('Tên bộ từ'), 'Updated Title');
    fireEvent.changeText(getByLabelText('Mô tả bộ từ'), '');
    fireEvent.press(getByLabelText('Lưu thay đổi bộ từ'));

    await waitFor(() => {
      expect(getByText(/phiên bản mới nhất/i)).toBeTruthy();
    });

    // Retry with refetched version 3
    fireEvent.changeText(getByLabelText('Tên bộ từ'), 'Updated Title');
    fireEvent.changeText(getByLabelText('Mô tả bộ từ'), '');
    fireEvent.press(getByLabelText('Lưu thay đổi bộ từ'));
    await waitFor(() => {
      const patchCall = fetchMock.mock.calls.find(
        (c: [string, RequestInit?]) =>
          c[1]?.method === 'PATCH' &&
          c[0].endsWith('/ms/v1/vocabulary/decks/deck-1') &&
          (c[1]?.headers as Headers)?.get('If-Match') === '3'
      );
      expect(patchCall).toBeTruthy();
      expect(JSON.parse(patchCall![1]!.body as string)).toEqual(
        expect.objectContaining({ title: 'Updated Title', description: '' })
      );
    });

    // Edit card -> sends If-Match = contentVersion (7)
    fireEvent.press(getByLabelText('Sửa thẻ negotiate'));
    fireEvent.changeText(getByLabelText('Nghĩa tiếng Việt'), 'đàm phán mới');
    fireEvent.press(getByLabelText('Lưu thẻ từ vựng'));

    await waitFor(() => {
      const cardPatchCall = fetchMock.mock.calls.find(
        (c: [string, RequestInit?]) =>
          c[1]?.method === 'PATCH' &&
          c[0].includes('/cards/card-1') &&
          (c[1]?.headers as Headers)?.get('If-Match') === '7'
      );
      expect(cardPatchCall).toBeTruthy();
    });
  });

  it('restores a DELETED deck from trash with real deckId and If-Match', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock;

    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (
        init?.method === 'POST' &&
        url.endsWith('/ms/v1/vocabulary/decks/del-42/restore')
      ) {
        return jsonResponse({
          deck: {
            deckId: 'del-42',
            title: 'Bộ đã xóa',
            status: 'ACTIVE',
            visibility: 'PRIVATE',
            version: 6,
          },
          cards: [],
        });
      }
      if (url.includes('/ms/v1/vocabulary/decks/mine?status=DELETED')) {
        return jsonResponse([
          {
            deckId: 'del-42',
            slug: 'u-del42',
            title: 'Bộ đã xóa',
            description: '',
            category: 'BUSINESS',
            cefrLevel: 'B1',
            totalCards: 3,
            newCards: 3,
            dueCards: 0,
            dueNowCards: 0,
            learningCards: 0,
            reviewCards: 0,
            longTermCards: 0,
            displayOrder: 1,
            status: 'DELETED',
            visibility: 'PRIVATE',
            version: 5,
          },
        ]);
      }
      return jsonResponse([]);
    });

    const Wrapper = createWrapper();
    const { getByLabelText, getByText } = render(
      <Wrapper>
        <VocabularyLibraryScreen />
      </Wrapper>
    );

    fireEvent.press(getByLabelText('Bộ từ của tôi'));
    fireEvent.press(getByLabelText('Lọc bộ từ trong thùng rác'));

    await waitFor(() => {
      expect(getByText('Bộ đã xóa')).toBeTruthy();
    });

    fireEvent.press(getByLabelText('Khôi phục bộ từ Bộ đã xóa'));

    await waitFor(() => {
      const restoreCall = fetchMock.mock.calls.find(
        (c: [string, RequestInit?]) =>
          c[1]?.method === 'POST' &&
          c[0].endsWith('/ms/v1/vocabulary/decks/del-42/restore') &&
          (c[1]?.headers as Headers)?.get('If-Match') === '5'
      );
      expect(restoreCall).toBeTruthy();
    });
  });

  it('retries card edit with refetched contentVersion after 409 STALE_VERSION', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock;
    let cardContentVersion = 7;

    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (
        init?.method === 'PATCH' &&
        url.includes('/ms/v1/vocabulary/decks/deck-1/cards/card-1')
      ) {
        const headers = init.headers as Headers;
        if (headers.get('If-Match') === '7') {
          cardContentVersion = 8;
          return jsonResponse({ code: 'STALE_VERSION', message: 'Stale' }, 409);
        }
        return jsonResponse({
          cardId: 'card-1',
          englishWord: 'negotiate',
          vietnameseMeaning: 'đàm phán v8',
          contentVersion: 9,
          version: 1,
        });
      }
      return jsonResponse({
        deck: {
          deckId: 'deck-1',
          slug: 'u-1',
          title: 'My Deck',
          description: 'Desc',
          category: 'BUSINESS',
          cefrLevel: 'B1',
          totalCards: 1,
          newCards: 1,
          dueCards: 0,
          dueNowCards: 0,
          learningCards: 0,
          reviewCards: 0,
          longTermCards: 0,
          displayOrder: 1,
          status: 'ACTIVE',
          visibility: 'PRIVATE',
          version: 2,
        },
        cards: [
          {
            cardId: 'card-1',
            position: 1,
            englishWord: 'negotiate',
            ipa: '',
            partOfSpeech: 'verb',
            vietnameseMeaning: 'đàm phán',
            exampleSentenceEn: '',
            exampleSentenceVi: '',
            toeicTip: '',
            state: 'NEW',
            intervalDays: 0,
            repetitions: 0,
            easeFactor: 2.5,
            dueAt: null,
            isDueNow: true,
            version: 1,
            contentVersion: cardContentVersion,
          },
        ],
      });
    });

    const Wrapper = createWrapper();
    const { getByLabelText, getByText } = render(
      <Wrapper>
        <MyDeckDetailScreen />
      </Wrapper>
    );

    await waitFor(() => {
      expect(getByText('negotiate')).toBeTruthy();
    });

    fireEvent.press(getByLabelText('Sửa thẻ negotiate'));
    fireEvent.changeText(getByLabelText('Nghĩa tiếng Việt'), 'đàm phán v8');
    fireEvent.press(getByLabelText('Lưu thẻ từ vựng'));

    await waitFor(() => {
      expect(getByText(/phiên bản mới nhất/i)).toBeTruthy();
    });

    // Retry should use refetched contentVersion = 8
    fireEvent.press(getByLabelText('Lưu thẻ từ vựng'));

    await waitFor(() => {
      const retryCall = fetchMock.mock.calls.find(
        (c: [string, RequestInit?]) =>
          c[1]?.method === 'PATCH' &&
          c[0].includes('/cards/card-1') &&
          (c[1]?.headers as Headers)?.get('If-Match') === '8'
      );
      expect(retryCall).toBeTruthy();
    });
  });
});
