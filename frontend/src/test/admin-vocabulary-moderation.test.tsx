import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AdminVocabularyListPage } from '@/pages/admin/AdminVocabularyListPage';
import { AdminVocabularyDetailPage } from '@/pages/admin/AdminVocabularyDetailPage';
import * as vocabApi from '@/api/vocabulary';
import { ApiError } from '@/types/api';

vi.mock('@/api/vocabulary', () => ({
  getAdminVocabularyDecks: vi.fn(),
  getAdminVocabularyDeckDetail: vi.fn(),
  getAdminVocabularyDeckAudit: vi.fn(),
  removeAdminVocabularyDeck: vi.fn(),
  restoreAdminVocabularyDeck: vi.fn(),
  getAdminVocabularyUserUsage: vi.fn(),
}));

function renderWithProviders(ui: React.ReactElement, initialEntry = '/admin/vocabulary') {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/admin/vocabulary" element={ui} />
          <Route path="/admin/vocabulary/:deckId" element={ui} />
          <Route path="/login" element={<div>Login Page</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

const sampleDeckSummary = {
  deckId: '11111111-1111-1111-1111-111111111111',
  slug: 'toeic-core',
  title: 'TOEIC Core <script>alert(1)</script>',
  description: 'Core vocab',
  category: 'BUSINESS',
  cefrLevel: 'B1',
  ownerType: 'USER',
  owner: {
    ownerId: '22222222-2222-2222-2222-222222222222',
    ownerDisplayName: null,
  },
  visibility: 'PUBLIC' as const,
  status: 'ACTIVE' as const,
  version: 3,
  cardCount: 10,
  license: 'CC_BY',
  authorAttribution: 'Teacher A',
  removedAt: null,
  removedReasonCode: null,
  removedNote: null,
  createdAt: '2026-12-17T00:00:00Z',
  updatedAt: '2026-12-17T01:00:00Z',
};

describe('AdminVocabularyModeration (VG-V4b)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders list, filters by scope/status/q, paginates, and escapes XSS in title', async () => {
    vi.mocked(vocabApi.getAdminVocabularyDecks).mockResolvedValue({
      items: [sampleDeckSummary],
      page: 0,
      size: 20,
      totalElements: 25,
      totalPages: 2,
    });

    const { container } = renderWithProviders(<AdminVocabularyListPage />);

    expect(await screen.findByText(/TOEIC Core <script>alert\(1\)<\/script>/)).toBeInTheDocument();
    expect(container.querySelector('script')).toBeNull();
    expect(screen.getByText('22222222…')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Phạm vi'), { target: { value: 'SYSTEM' } });
    await waitFor(() => {
      expect(vocabApi.getAdminVocabularyDecks).toHaveBeenCalledWith(
        expect.objectContaining({ scope: 'SYSTEM', page: 0, size: 20 })
      );
    });

    fireEvent.change(screen.getByLabelText('Trạng thái'), { target: { value: 'REMOVED' } });
    await waitFor(() => {
      expect(vocabApi.getAdminVocabularyDecks).toHaveBeenCalledWith(
        expect.objectContaining({ status: 'REMOVED', page: 0 })
      );
    });

    fireEvent.change(screen.getByLabelText('Tìm kiếm theo tiêu đề / mô tả'), {
      target: { value: '<script>q</script>' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Tìm/i }));
    await waitFor(() => {
      expect(vocabApi.getAdminVocabularyDecks).toHaveBeenCalledWith(
        expect.objectContaining({ q: '<script>q</script>', page: 0 })
      );
    });

    fireEvent.click(screen.getByRole('button', { name: /Sau/i }));
    await waitFor(() => {
      expect(vocabApi.getAdminVocabularyDecks).toHaveBeenCalledWith(
        expect.objectContaining({ page: 1 })
      );
    });
  });

  it('validates userId UUID in Quota lookup and displays usage', async () => {
    vi.mocked(vocabApi.getAdminVocabularyDecks).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
    });
    vi.mocked(vocabApi.getAdminVocabularyUserUsage).mockResolvedValue({
      userId: '550e8400-e29b-41d4-a716-446655440000',
      activeDecks: 4,
      totalCards: 120,
    });

    renderWithProviders(<AdminVocabularyListPage />);
    await screen.findByText(/Không có bộ từ vựng nào phù hợp/i);

    fireEvent.change(screen.getByLabelText(/Mã người dùng/i), {
      target: { value: 'not-a-uuid' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Tra cứu quota/i }));

    expect(await screen.findByText(/đúng định dạng UUID/i)).toBeInTheDocument();
    expect(vocabApi.getAdminVocabularyUserUsage).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText(/Mã người dùng/i), {
      target: { value: '550e8400-e29b-41d4-a716-446655440000' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Tra cứu quota/i }));

    expect(await screen.findByText('120')).toBeInTheDocument();
    expect(screen.getByText('4')).toBeInTheDocument();
  });

  it('shows 401, 403, 429, 500 error states on list page', async () => {
    for (const [status, expectedText] of [
      [401, /hết hạn/i],
      [403, /không có quyền/i],
      [429, /quá nhanh/i],
      [500, /sự cố tạm thời/i],
    ] as const) {
      vi.mocked(vocabApi.getAdminVocabularyDecks).mockRejectedValueOnce(
        new ApiError(status, 'err')
      );
      const { unmount } = renderWithProviders(<AdminVocabularyListPage />);
      expect(await screen.findByText(expectedText)).toBeInTheDocument();
      unmount();
    }
  });

  it('renders detail + audit, validates remove form, sends If-Match, and handles 409 STALE_VERSION', async () => {
    vi.mocked(vocabApi.getAdminVocabularyDeckDetail)
      .mockResolvedValueOnce({
        deck: { ...sampleDeckSummary, totalCards: 1, newCards: 0, dueCards: 0, dueNowCards: 0, learningCards: 0, reviewCards: 0, longTermCards: 0, displayOrder: 1 },
        cards: [
          {
            cardId: 'c1',
            position: 1,
            englishWord: 'negotiate',
            ipa: '/nɪˈɡoʊʃieɪt/',
            partOfSpeech: 'verb',
            vietnameseMeaning: 'đàm phán',
            exampleSentenceEn: 'We negotiate.',
            exampleSentenceVi: 'Chúng tôi đàm phán.',
            toeicTip: null,
            state: 'NEW',
            intervalDays: 0,
            repetitions: 0,
            easeFactor: 2.5,
            dueAt: null,
            isDueNow: false,
            version: 1,
          },
        ],
      })
      .mockResolvedValueOnce({
        deck: { ...sampleDeckSummary, version: 4, totalCards: 1, newCards: 0, dueCards: 0, dueNowCards: 0, learningCards: 0, reviewCards: 0, longTermCards: 0, displayOrder: 1 },
        cards: [],
      });

    vi.mocked(vocabApi.getAdminVocabularyDeckAudit).mockResolvedValue([
      {
        auditId: 10,
        deckId: sampleDeckSummary.deckId,
        actorId: '99999999-9999-9999-9999-999999999999',
        actorRole: 'ADMIN',
        action: 'PUBLISH',
        fromStatus: 'ACTIVE',
        fromVisibility: 'PRIVATE',
        toStatus: 'ACTIVE',
        toVisibility: 'PUBLIC',
        reasonCode: null,
        note: '<script>note</script>',
        at: '2026-12-17T01:00:00Z',
      },
    ]);

    vi.mocked(vocabApi.removeAdminVocabularyDeck)
      .mockRejectedValueOnce(
        new ApiError(409, 'stale', { code: 'STALE_VERSION' })
      )
      .mockResolvedValueOnce({ ...sampleDeckSummary, status: 'REMOVED', version: 5 });

    renderWithProviders(
      <AdminVocabularyDetailPage />,
      `/admin/vocabulary/${sampleDeckSummary.deckId}`
    );

    expect(await screen.findByText('negotiate')).toBeInTheDocument();
    expect(screen.getByText('Người dùng')).toBeInTheDocument();
    expect(screen.getByText(/<script>note<\/script>/)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Gỡ bộ từ/i }));
    fireEvent.click(screen.getByRole('button', { name: /Xác nhận gỡ/i }));
    expect(await screen.findByText(/Vui lòng chọn lý do gỡ/i)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText(/Lý do gỡ/i), { target: { value: 'SPAM' } });
    fireEvent.change(screen.getByLabelText(/Ghi chú chi tiết/i), {
      target: { value: 'Spam content' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Xác nhận gỡ/i }));

    await waitFor(() => {
      expect(vocabApi.removeAdminVocabularyDeck).toHaveBeenCalledWith(
        sampleDeckSummary.deckId,
        3,
        { reasonCode: 'SPAM', note: 'Spam content' }
      );
    });

    expect(await screen.findByText(/cập nhật ở nơi khác/i)).toBeInTheDocument();

    // Retry after refetch with updated version 4
    fireEvent.click(screen.getByRole('button', { name: /Gỡ bộ từ/i }));
    fireEvent.change(screen.getByLabelText(/Lý do gỡ/i), { target: { value: 'SPAM' } });
    fireEvent.change(screen.getByLabelText(/Ghi chú chi tiết/i), {
      target: { value: 'Retry' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Xác nhận gỡ/i }));

    await waitFor(() => {
      expect(vocabApi.removeAdminVocabularyDeck).toHaveBeenCalledWith(
        sampleDeckSummary.deckId,
        4,
        { reasonCode: 'SPAM', note: 'Retry' }
      );
    });
  });

  it('requires restoreAs (no default), hides PRIVATE for SYSTEM deck, and prevents double submit', async () => {
    vi.mocked(vocabApi.getAdminVocabularyDeckDetail).mockResolvedValue({
      deck: {
        ...sampleDeckSummary,
        ownerType: 'SYSTEM',
        status: 'REMOVED',
        version: 7,
        totalCards: 0,
        newCards: 0,
        dueCards: 0,
        dueNowCards: 0,
        learningCards: 0,
        reviewCards: 0,
        longTermCards: 0,
        displayOrder: 1,
      },
      cards: [],
    });
    vi.mocked(vocabApi.getAdminVocabularyDeckAudit).mockResolvedValue([]);
    vi.mocked(vocabApi.restoreAdminVocabularyDeck).mockImplementation(
      () => new Promise(() => {})
    );

    renderWithProviders(
      <AdminVocabularyDetailPage />,
      `/admin/vocabulary/${sampleDeckSummary.deckId}`
    );

    fireEvent.click(await screen.findByRole('button', { name: /Khôi phục/i }));

    // PRIVATE option must not exist for SYSTEM deck
    expect(screen.queryByLabelText(/Riêng tư/i)).toBeNull();
    const publicRadio = screen.getByLabelText(/Công khai/i) as HTMLInputElement;
    expect(publicRadio.checked).toBe(false);

    // Submit without selecting restoreAs -> validation error
    fireEvent.click(screen.getByRole('button', { name: /Xác nhận khôi phục/i }));
    expect(
      await screen.findByText(/Vui lòng chọn trạng thái hiển thị khi khôi phục/i)
    ).toBeInTheDocument();

    // Select PUBLIC and double click submit -> only 1 call
    fireEvent.click(publicRadio);
    const submitBtn = screen.getByRole('button', { name: /Xác nhận khôi phục/i });
    fireEvent.click(submitBtn);
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(vocabApi.restoreAdminVocabularyDeck).toHaveBeenCalledTimes(1);
    });
  });

  it('restores a USER deck as PRIVATE without refetching detail/audit and shows success message', async () => {
    vi.mocked(vocabApi.getAdminVocabularyDeckDetail).mockResolvedValue({
      deck: {
        ...sampleDeckSummary,
        ownerType: 'USER',
        status: 'REMOVED',
        version: 8,
        totalCards: 0,
        newCards: 0,
        dueCards: 0,
        dueNowCards: 0,
        learningCards: 0,
        reviewCards: 0,
        longTermCards: 0,
        displayOrder: 1,
      },
      cards: [],
    });
    vi.mocked(vocabApi.getAdminVocabularyDeckAudit).mockResolvedValue([]);
    vi.mocked(vocabApi.restoreAdminVocabularyDeck).mockResolvedValue({
      ...sampleDeckSummary,
      ownerType: 'USER',
      status: 'ACTIVE',
      visibility: 'PRIVATE',
      version: 9,
    });

    renderWithProviders(
      <AdminVocabularyDetailPage />,
      `/admin/vocabulary/${sampleDeckSummary.deckId}`
    );

    fireEvent.click(await screen.findByRole('button', { name: /Khôi phục/i }));

    const privateRadio = screen.getByLabelText(/Riêng tư/i) as HTMLInputElement;
    fireEvent.click(privateRadio);
    fireEvent.click(screen.getByRole('button', { name: /Xác nhận khôi phục/i }));

    expect(
      await screen.findByText(/Đã khôi phục ở chế độ riêng tư; bộ từ không còn thuộc phạm vi kiểm duyệt\./i)
    ).toBeInTheDocument();
    expect(vocabApi.restoreAdminVocabularyDeck).toHaveBeenCalledWith(
      sampleDeckSummary.deckId,
      8,
      { restoreAs: 'PRIVATE', note: undefined }
    );
    expect(vocabApi.getAdminVocabularyDeckDetail).toHaveBeenCalledTimes(1);
    expect(vocabApi.getAdminVocabularyDeckAudit).toHaveBeenCalledTimes(1);
  });
});
