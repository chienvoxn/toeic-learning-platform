import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent, cleanup, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { TeacherVocabularyListPage } from '@/pages/teacher/vocabulary/TeacherVocabularyListPage';
import { TeacherVocabularyCreatePage } from '@/pages/teacher/vocabulary/TeacherVocabularyCreatePage';
import { TeacherVocabularyDetailPage } from '@/pages/teacher/vocabulary/TeacherVocabularyDetailPage';
import { ApiError } from '@/types/api';
import * as vocabApi from '@/api/vocabulary';
import {
  VOCABULARY_CATEGORIES,
  type DeckDetailView,
  type DeckSummaryView,
  type FlashcardDetailView,
} from '@/types/vocabulary';

vi.mock('@/api/vocabulary', () => ({
  getMyVocabularyDecks: vi.fn(),
  getVocabularyDeckDetail: vi.fn(),
  createVocabularyDeck: vi.fn(),
  updateVocabularyDeck: vi.fn(),
  publishVocabularyDeck: vi.fn(),
  transitionVocabularyDeck: vi.fn(),
  deleteVocabularyDeck: vi.fn(),
  createVocabularyCard: vi.fn(),
  updateVocabularyCard: vi.fn(),
  deleteVocabularyCard: vi.fn(),
  restoreVocabularyCard: vi.fn(),
  reorderVocabularyCards: vi.fn(),
}));

function renderRoutes(initialEntries: string[]) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={initialEntries}>
        <Routes>
          <Route path="/teacher/vocabulary" element={<TeacherVocabularyListPage />} />
          <Route path="/teacher/vocabulary/new" element={<TeacherVocabularyCreatePage />} />
          <Route path="/teacher/vocabulary/:deckId" element={<TeacherVocabularyDetailPage />} />
          <Route path="/login" element={<div>Login Page</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

const sampleDeck: DeckSummaryView = {
  deckId: 'deck-1',
  slug: 'u-abc123',
  title: 'TOEIC Business',
  description: 'Business vocabulary',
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
  visibility: 'PRIVATE',
  status: 'ACTIVE',
  version: 3,
  license: 'OWNER_CREATED',
  authorAttribution: 'Teacher A',
};

const sampleCard1: FlashcardDetailView = {
  cardId: 'card-1',
  position: 1,
  englishWord: 'negotiate',
  ipa: '/nɪˈɡoʊ.ʃi.eɪt/',
  partOfSpeech: 'verb',
  vietnameseMeaning: 'đàm phán',
  exampleSentenceEn: 'We negotiate contracts.',
  exampleSentenceVi: 'Chúng tôi đàm phán hợp đồng.',
  toeicTip: 'Part 5',
  state: 'NEW',
  intervalDays: 0,
  repetitions: 0,
  easeFactor: 2.5,
  dueAt: null,
  isDueNow: false,
  version: 1,
  contentVersion: 7,
};

const sampleCard2: FlashcardDetailView = {
  ...sampleCard1,
  cardId: 'card-2',
  position: 2,
  englishWord: 'invoice',
  vietnameseMeaning: 'hóa đơn',
  contentVersion: 4,
};

const sampleDetail: DeckDetailView = {
  deck: sampleDeck,
  cards: [sampleCard1, sampleCard2],
};

describe('VG-V4a Teacher Vocabulary Management', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders deck list, switches status tabs, and shows REMOVED read-only reason', async () => {
    vi.mocked(vocabApi.getMyVocabularyDecks).mockImplementation(async (status) => {
      if (status === 'ARCHIVED') {
        return [{ ...sampleDeck, deckId: 'deck-2', title: 'Archived Deck', status: 'ARCHIVED' }];
      }
      if (status === 'DELETED') {
        return [
          {
            ...sampleDeck,
            deckId: 'deck-3',
            title: 'Removed Deck',
            status: 'REMOVED',
            removedReasonCode: 'COPYRIGHT',
          },
        ];
      }
      return [sampleDeck];
    });

    renderRoutes(['/teacher/vocabulary']);

    expect(await screen.findByText('TOEIC Business')).toBeInTheDocument();
    expect(screen.getByText('PRIVATE')).toBeInTheDocument();
    expect(screen.getByText('OWNER_CREATED')).toBeInTheDocument();
    expect(screen.getByText('2 thẻ')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: 'Đã lưu trữ' }));
    expect(await screen.findByText('Archived Deck')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: 'Thùng rác (30 ngày)' }));
    expect(await screen.findByText('Removed Deck')).toBeInTheDocument();
    expect(screen.getByText(/COPYRIGHT/)).toBeInTheDocument();
  });

  it('creates a deck with OTHER category, prevents double submit, and handles QUOTA_EXCEEDED', async () => {
    let resolveCreate: (v: DeckDetailView) => void;
    vi.mocked(vocabApi.createVocabularyDeck).mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveCreate = resolve;
        })
    );

    renderRoutes(['/teacher/vocabulary/new']);

    fireEvent.change(screen.getByLabelText('Tiêu đề *'), {
      target: { value: 'New Custom Deck' },
    });
    fireEvent.change(screen.getByLabelText('Chủ đề *'), {
      target: { value: 'OTHER' },
    });

    const submitBtn = screen.getByRole('button', { name: 'Tạo bộ từ vựng' });
    fireEvent.click(submitBtn);
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(vocabApi.createVocabularyDeck).toHaveBeenCalledTimes(1);
    });
    expect(vocabApi.createVocabularyDeck).toHaveBeenCalledWith(
      {
        title: 'New Custom Deck',
        description: '',
        category: 'OTHER',
        cefrLevel: 'B1',
      },
      expect.anything()
    );

    resolveCreate!(sampleDetail);
    await waitFor(() => {
      expect(vocabApi.getVocabularyDeckDetail).toHaveBeenCalled();
    });
  });

  it('shows QUOTA_EXCEEDED details on deck creation failure', async () => {
    vi.mocked(vocabApi.createVocabularyDeck).mockRejectedValue(
      new ApiError(409, 'Quota exceeded', {
        code: 'QUOTA_EXCEEDED',
        details: { limit: 200, current: 200 },
      })
    );

    renderRoutes(['/teacher/vocabulary/new']);
    fireEvent.change(screen.getByLabelText('Tiêu đề *'), {
      target: { value: 'Deck 201' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Tạo bộ từ vựng' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('200/200');
  });

  it('edits metadata with If-Match version and handles 409 STALE_VERSION with reload', async () => {
    vi.mocked(vocabApi.getVocabularyDeckDetail).mockResolvedValue(sampleDetail);
    vi.mocked(vocabApi.updateVocabularyDeck).mockRejectedValue(
      new ApiError(409, 'Stale version', { code: 'STALE_VERSION' })
    );

    renderRoutes(['/teacher/vocabulary/deck-1']);
    await screen.findByDisplayValue('TOEIC Business');

    fireEvent.change(screen.getByLabelText('Tiêu đề *'), {
      target: { value: 'Updated Title' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thông tin' }));

    await waitFor(() => {
      expect(vocabApi.updateVocabularyDeck).toHaveBeenCalledWith('deck-1', 3, {
        title: 'Updated Title',
        description: 'Business vocabulary',
        category: 'BUSINESS',
        cefrLevel: 'B1',
      });
    });

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Bộ từ vựng đã được cập nhật ở nơi khác');
    fireEvent.click(screen.getByRole('button', { name: 'Tải lại' }));
    expect(vocabApi.getVocabularyDeckDetail).toHaveBeenCalledTimes(2);
  });

  it('validates publish dialog, shows COPY_NOT_PUBLISHABLE, and submits valid publish', async () => {
    vi.mocked(vocabApi.getVocabularyDeckDetail).mockResolvedValue({
      ...sampleDetail,
      deck: { ...sampleDeck, copiedFromDeckId: null },
    });
    vi.mocked(vocabApi.publishVocabularyDeck).mockResolvedValue({
      ...sampleDetail,
      deck: { ...sampleDeck, visibility: 'PUBLIC' },
    });

    renderRoutes(['/teacher/vocabulary/deck-1']);
    await screen.findByText('TOEIC Business');

    fireEvent.click(screen.getByRole('button', { name: 'Đăng công khai' }));
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận đăng' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('xác nhận');

    fireEvent.click(
      screen.getByRole('checkbox', { name: /Tôi xác nhận có đủ quyền hợp pháp/i })
    );
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận đăng' }));

    await waitFor(() => {
      expect(vocabApi.publishVocabularyDeck).toHaveBeenCalledWith('deck-1', 3, {
        license: 'OWNER_CREATED',
        authorAttribution: 'Teacher A',
        sourceNote: undefined,
        rightsConfirmed: true,
      });
    });
  });

  it('manages cards: edit uses If-Match from contentVersion, restore deleted, reorder, and escapes XSS', async () => {
    const xssCard: FlashcardDetailView = {
      ...sampleCard1,
      englishWord: '<script>alert("xss")</script>',
      vietnameseMeaning: '<img src=x onerror=alert(1)>',
    };
    const deletedCard: FlashcardDetailView = {
      ...sampleCard2,
      deletedAt: '2026-12-17T00:00:00Z',
    };

    vi.mocked(vocabApi.getVocabularyDeckDetail).mockImplementation(async (_id, incDel) => ({
      deck: sampleDeck,
      cards: incDel ? [xssCard, deletedCard] : [xssCard, sampleCard2],
    }));
    vi.mocked(vocabApi.updateVocabularyCard).mockResolvedValue(xssCard);
    vi.mocked(vocabApi.reorderVocabularyCards).mockResolvedValue([sampleCard2, xssCard]);
    vi.mocked(vocabApi.restoreVocabularyCard).mockResolvedValue(sampleCard2);

    renderRoutes(['/teacher/vocabulary/deck-1']);
    const xssCell = await screen.findByText('<script>alert("xss")</script>');
    expect(xssCell.tagName).toBe('DIV');
    expect(document.querySelector('script')).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Sửa <script>alert("xss")</script>' }));
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi' }));

    await waitFor(() => {
      expect(vocabApi.updateVocabularyCard).toHaveBeenCalledWith(
        'deck-1',
        'card-1',
        7,
        expect.objectContaining({ englishWord: '<script>alert("xss")</script>' })
      );
    });

    fireEvent.click(screen.getByRole('button', { name: 'Di chuyển <script>alert("xss")</script> xuống' }));
    await waitFor(() => {
      expect(vocabApi.reorderVocabularyCards).toHaveBeenCalledWith('deck-1', {
        orderedCardIds: ['card-2', 'card-1'],
      });
    });

    fireEvent.click(screen.getByLabelText('Hiện thẻ đã xóa'));
    const restoreBtn = await screen.findByRole('button', { name: 'Khôi phục' });
    fireEvent.click(restoreBtn);
    await waitFor(() => {
      expect(vocabApi.restoreVocabularyCard).toHaveBeenCalledWith('deck-1', 'card-2');
    });
  });

  it('handles 401 redirect and 403/404/428/429/500 error states', async () => {
    vi.mocked(vocabApi.getMyVocabularyDecks).mockRejectedValueOnce(
      new ApiError(401, 'Unauthorized')
    );
    renderRoutes(['/teacher/vocabulary']);
    expect(await screen.findByText('Login Page')).toBeInTheDocument();

    for (const status of [403, 404, 428, 429, 500]) {
      cleanup();
      vi.mocked(vocabApi.getMyVocabularyDecks).mockRejectedValueOnce(
        new ApiError(status, `Err ${status}`)
      );
      renderRoutes(['/teacher/vocabulary']);
      expect(await screen.findByRole('button', { name: 'Thử lại' })).toBeInTheDocument();
    }
  });

  it('recovers from 409 STALE_VERSION on card update by refetching new contentVersion', async () => {
    const updatedCard: FlashcardDetailView = {
      ...sampleCard1,
      contentVersion: 12,
    };
    vi.mocked(vocabApi.getVocabularyDeckDetail)
      .mockResolvedValueOnce(sampleDetail)
      .mockResolvedValueOnce({
        deck: sampleDeck,
        cards: [updatedCard, sampleCard2],
      });
    vi.mocked(vocabApi.updateVocabularyCard)
      .mockRejectedValueOnce(new ApiError(409, 'Stale version', { code: 'STALE_VERSION' }))
      .mockResolvedValueOnce(updatedCard);

    renderRoutes(['/teacher/vocabulary/deck-1']);
    await screen.findByText('negotiate');

    fireEvent.click(screen.getByRole('button', { name: 'Sửa negotiate' }));
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi' }));

    expect(await screen.findByRole('button', { name: 'Tải lại' })).toBeInTheDocument();
    await waitFor(() => {
      expect(vocabApi.getVocabularyDeckDetail).toHaveBeenCalledTimes(2);
    });

    fireEvent.click(screen.getByRole('button', { name: 'Sửa negotiate' }));
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi' }));

    await waitFor(() => {
      expect(vocabApi.updateVocabularyCard).toHaveBeenNthCalledWith(
        2,
        'deck-1',
        'card-1',
        12,
        expect.objectContaining({ englishWord: 'negotiate' })
      );
    });
  });

  it('recovers from 409 STALE_VERSION on publish by refetching new deck version', async () => {
    const refreshedDeck: DeckSummaryView = {
      ...sampleDeck,
      version: 9,
    };
    vi.mocked(vocabApi.getVocabularyDeckDetail)
      .mockResolvedValueOnce(sampleDetail)
      .mockResolvedValueOnce({
        deck: refreshedDeck,
        cards: [sampleCard1, sampleCard2],
      });
    vi.mocked(vocabApi.publishVocabularyDeck)
      .mockRejectedValueOnce(new ApiError(409, 'Stale version', { code: 'STALE_VERSION' }))
      .mockResolvedValueOnce({
        deck: { ...refreshedDeck, visibility: 'PUBLIC' },
        cards: [sampleCard1, sampleCard2],
      });

    renderRoutes(['/teacher/vocabulary/deck-1']);
    await screen.findByText('TOEIC Business');

    fireEvent.click(screen.getByRole('button', { name: 'Đăng công khai' }));
    fireEvent.click(
      screen.getByRole('checkbox', { name: /Tôi xác nhận có đủ quyền hợp pháp/i })
    );
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận đăng' }));

    expect(await screen.findByRole('button', { name: 'Tải lại' })).toBeInTheDocument();
    await waitFor(() => {
      expect(vocabApi.getVocabularyDeckDetail).toHaveBeenCalledTimes(2);
    });

    fireEvent.click(screen.getByRole('button', { name: 'Đăng công khai' }));
    fireEvent.click(
      screen.getByRole('checkbox', { name: /Tôi xác nhận có đủ quyền hợp pháp/i })
    );
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận đăng' }));

    await waitFor(() => {
      expect(vocabApi.publishVocabularyDeck).toHaveBeenNthCalledWith(
        2,
        'deck-1',
        9,
        expect.objectContaining({ rightsConfirmed: true })
      );
    });
  });

  it('matches backend categories (includes SHOPPING, excludes TECHNOLOGY) and selects SHOPPING on detail', async () => {
    expect([...VOCABULARY_CATEGORIES]).toEqual([
      'BUSINESS',
      'OFFICE',
      'TRAVEL',
      'SHOPPING',
      'FINANCE',
      'OTHER',
    ]);
    expect(VOCABULARY_CATEGORIES).not.toContain('TECHNOLOGY');

    vi.mocked(vocabApi.getVocabularyDeckDetail).mockResolvedValueOnce({
      deck: { ...sampleDeck, category: 'SHOPPING' },
      cards: [sampleCard1],
    });

    renderRoutes(['/teacher/vocabulary/deck-1']);
    const categorySelect = (await screen.findByLabelText('Chủ đề')) as HTMLSelectElement;
    expect(categorySelect.value).toBe('SHOPPING');
  });

  it('preserves unsaved metadata edits across card additions and syncs when deck.version changes', async () => {
    const afterCardAdd: DeckDetailView = {
      deck: { ...sampleDeck, totalCards: 3 },
      cards: [sampleCard1, sampleCard2],
    };
    const afterMetaSave: DeckDetailView = {
      deck: { ...sampleDeck, title: 'Server Saved Title', version: 4 },
      cards: [sampleCard1, sampleCard2],
    };

    vi.mocked(vocabApi.getVocabularyDeckDetail)
      .mockResolvedValueOnce(sampleDetail)
      .mockResolvedValueOnce(afterCardAdd)
      .mockResolvedValueOnce(afterMetaSave);
    vi.mocked(vocabApi.createVocabularyCard).mockResolvedValueOnce(sampleCard2);
    vi.mocked(vocabApi.updateVocabularyDeck).mockResolvedValueOnce(afterMetaSave);

    renderRoutes(['/teacher/vocabulary/deck-1']);
    const titleInput = (await screen.findByLabelText('Tiêu đề *')) as HTMLInputElement;
    fireEvent.change(titleInput, { target: { value: 'Unsaved Draft Title' } });

    fireEvent.click(screen.getByRole('button', { name: 'Thêm thẻ' }));
    fireEvent.change(screen.getByLabelText('Từ tiếng Anh *'), { target: { value: 'contract' } });
    fireEvent.change(screen.getByLabelText('Nghĩa tiếng Việt *'), { target: { value: 'hợp đồng' } });
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Thêm thẻ' }));

    await waitFor(() => {
      expect(vocabApi.getVocabularyDeckDetail).toHaveBeenCalledTimes(2);
    });
    expect(titleInput.value).toBe('Unsaved Draft Title');

    fireEvent.click(screen.getByRole('button', { name: 'Lưu thông tin' }));
    await waitFor(() => {
      expect(titleInput.value).toBe('Server Saved Title');
    });
  });

  it('refetches list on archive/delete 409 STALE_VERSION and closes delete modal on error', async () => {
    const refreshedDeck: DeckSummaryView = { ...sampleDeck, version: 8 };
    vi.mocked(vocabApi.getMyVocabularyDecks)
      .mockResolvedValueOnce([sampleDeck])
      .mockResolvedValueOnce([refreshedDeck])
      .mockResolvedValueOnce([refreshedDeck]);
    vi.mocked(vocabApi.transitionVocabularyDeck)
      .mockRejectedValueOnce(new ApiError(409, 'Stale version', { code: 'STALE_VERSION' }))
      .mockResolvedValueOnce({ deck: { ...refreshedDeck, status: 'ARCHIVED' }, cards: [] });
    vi.mocked(vocabApi.deleteVocabularyDeck).mockRejectedValueOnce(
      new ApiError(409, 'Stale version', { code: 'STALE_VERSION' })
    );

    renderRoutes(['/teacher/vocabulary']);
    await screen.findByText('TOEIC Business');

    fireEvent.click(screen.getByRole('button', { name: 'Lưu trữ' }));
    await waitFor(() => {
      expect(vocabApi.getMyVocabularyDecks).toHaveBeenCalledTimes(2);
    });
    expect(screen.getByRole('alert')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Lưu trữ' }));
    await waitFor(() => {
      expect(vocabApi.transitionVocabularyDeck).toHaveBeenNthCalledWith(2, 'deck-1', 8, 'archive');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Xóa' }));
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận xóa' }));

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    expect(screen.getByRole('alert')).toBeInTheDocument();
  });
});
