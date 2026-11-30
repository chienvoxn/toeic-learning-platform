import { describe, it, expect, vi, beforeEach } from 'vitest';
import { act, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Routes, Route, useNavigate } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import {
  DeckSummaryView,
  DeckDetailView,
  StudyQueueView,
  LearnerVocabularyProgressView,
  ReviewHistoryPageView,
  SubmitReviewResponse,
} from '@/types/vocabulary';
import { VocabularyLibraryPage } from '@/pages/learner/VocabularyLibraryPage';
import { VocabularyDeckDetailPage } from '@/pages/learner/VocabularyDeckDetailPage';
import { FlashcardStudyPage } from '@/pages/learner/FlashcardStudyPage';
import { FlashcardPreviewPage } from '@/pages/learner/FlashcardPreviewPage';
import { LearnerLayout } from '@/layouts/LearnerLayout';
import { LearnerDashboardPage } from '@/pages/learner/LearnerDashboardPage';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => 'mock-jwt-token',
  setAuthToken: vi.fn(),
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: activeStudyLearnerId,
      email: 'learner@toeic.vn',
      displayName: 'Nguyen Van Learner',
      role: 'LEARNER',
      roles: ['LEARNER'],
    },
    roles: ['LEARNER'],
    permissions: ['learner'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: () => true,
    hasPermission: () => true,
    logout: vi.fn(),
  }),
}));

function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        gcTime: 0,
      },
      mutations: {
        retry: false,
      },
    },
  });
}

const mockDecks: DeckSummaryView[] = [
  {
    deckId: 'a1111111-1111-4111-8111-111111111101',
    slug: 'business-contracts',
    title: 'Business & Contracts',
    description: 'Từ vựng đàm phán hợp đồng thương mại',
    category: 'BUSINESS',
    cefrLevel: 'B1',
    totalCards: 20,
    newCards: 10,
    dueCards: 5,
    dueNowCards: 5,
    learningCards: 2,
    reviewCards: 8,
    longTermCards: 5,
    displayOrder: 1,
  },
  {
    deckId: 'a1111111-1111-4111-8111-111111111102',
    slug: 'office-operations',
    title: 'Office & Operations',
    description: 'Từ vựng hành chính văn phòng',
    category: 'OFFICE',
    cefrLevel: 'B1',
    totalCards: 20,
    newCards: 15,
    dueCards: 3,
    dueNowCards: 3,
    learningCards: 1,
    reviewCards: 4,
    longTermCards: 2,
    displayOrder: 2,
  },
  {
    deckId: 'a1111111-1111-4111-8111-111111111103',
    slug: 'travel-hospitality',
    title: 'Travel & Hospitality',
    description: 'Từ vựng du lịch khách sạn',
    category: 'TRAVEL',
    cefrLevel: 'B1',
    totalCards: 20,
    newCards: 20,
    dueCards: 0,
    dueNowCards: 0,
    learningCards: 0,
    reviewCards: 0,
    longTermCards: 0,
    displayOrder: 3,
  },
  {
    deckId: 'a1111111-1111-4111-8111-111111111104',
    slug: 'shopping-logistics',
    title: 'Shopping & Logistics',
    description: 'Từ vựng mua sắm và kho vận',
    category: 'LOGISTICS',
    cefrLevel: 'B2',
    totalCards: 20,
    newCards: 20,
    dueCards: 0,
    dueNowCards: 0,
    learningCards: 0,
    reviewCards: 0,
    longTermCards: 0,
    displayOrder: 4,
  },
  {
    deckId: 'a1111111-1111-4111-8111-111111111105',
    slug: 'finance-banking',
    title: 'Finance & Banking',
    description: 'Từ vựng tài chính và ngân hàng',
    category: 'FINANCE',
    cefrLevel: 'B2',
    totalCards: 20,
    newCards: 20,
    dueCards: 0,
    dueNowCards: 0,
    learningCards: 0,
    reviewCards: 0,
    longTermCards: 0,
    displayOrder: 5,
  },
];

const mockProgress: LearnerVocabularyProgressView = {
  asOfUtc: '2026-11-29T00:00:00Z',
  totalCards: 100,
  newCards: 60,
  learningCards: 15,
  reviewCards: 25,
  dueCards: 8,
  dueNowCards: 8,
  longTermCards: 12,
  reviewedTodayCards: 14,
  totalReviews: 45,
  recallRatingRatePercent: 88,
  decks: [
    {
      deckId: 'a1111111-1111-4111-8111-111111111101',
      slug: 'business-contracts',
      title: 'Business & Contracts',
      category: 'BUSINESS',
      totalCards: 20,
      newCards: 10,
      learningCards: 2,
      reviewCards: 8,
      dueCards: 5,
      dueNowCards: 5,
      longTermCards: 5,
    },
  ],
};

const mockHistory: ReviewHistoryPageView = {
  items: [
    {
      reviewId: 'r1111111-1111-4111-8111-111111111001',
      cardId: 'c1111111-1111-4111-8111-111111111001',
      deckId: 'a1111111-1111-4111-8111-111111111101',
      deckTitle: 'Business & Contracts',
      englishWord: 'negotiate',
      rating: 'GOOD',
      previousState: 'LEARNING',
      newState: 'REVIEW',
      previousIntervalDays: 0,
      newIntervalDays: 1,
      intervalDurationSeconds: 86400,
      dueAt: '2026-11-30T00:00:00Z',
      reviewedAt: '2026-11-29T00:00:00Z',
      version: 1,
    },
  ],
  total: 1,
  page: 0,
  size: 10,
};

const mockStudyQueue: StudyQueueView = {
  generatedAt: '2026-11-29T00:00:00Z',
  dueCountTotal: 1,
  newCountTotal: 1,
  cards: [
    {
      cardId: 'c1111111-1111-4111-8111-111111111001',
      deckId: 'a1111111-1111-4111-8111-111111111101',
      deckTitle: 'Business & Contracts',
      category: 'BUSINESS',
      position: 1,
      englishWord: 'negotiate',
      ipa: 'nɪˈɡoʊ.ʃi.eɪt',
      partOfSpeech: 'v.',
      vietnameseMeaning: 'đàm phán, thương lượng',
      exampleSentenceEn: 'The team will negotiate the final contract terms.',
      exampleSentenceVi: 'Đội ngũ sẽ đàm phán các điều khoản hợp đồng cuối cùng.',
      toeicTip: 'Thường đi với giới từ with hoặc for.',
      currentState: 'REVIEW',
      intervalDays: 1,
      repetitions: 1,
      easeFactor: 2.5,
      version: 1,
      intervalPreviews: {
        AGAIN: { humanLabel: '10m', intervalDurationSeconds: 600 },
        HARD: { humanLabel: '12h', intervalDurationSeconds: 43200 },
        GOOD: { humanLabel: '1d', intervalDurationSeconds: 86400 },
        EASY: { humanLabel: '4d', intervalDurationSeconds: 345600 },
      },
    },
    {
      cardId: 'c1111111-1111-4111-8111-111111111002',
      deckId: 'a1111111-1111-4111-8111-111111111101',
      deckTitle: 'Business & Contracts',
      category: 'BUSINESS',
      position: 2,
      englishWord: 'obligated',
      ipa: 'ˈɑː.blɪ.ɡeɪ.tɪd',
      partOfSpeech: 'adj.',
      vietnameseMeaning: 'có nghĩa vụ, bắt buộc',
      exampleSentenceEn: 'The contractor is obligated to finish on schedule.',
      exampleSentenceVi: 'Nhà thầu có nghĩa vụ hoàn thành đúng tiến độ.',
      toeicTip: 'Cấu trúc be obligated to do something.',
      currentState: 'NEW',
      intervalDays: 0,
      repetitions: 0,
      easeFactor: 2.5,
      version: 0,
      intervalPreviews: {
        AGAIN: { humanLabel: '10m', intervalDurationSeconds: 600 },
        HARD: { humanLabel: '12h', intervalDurationSeconds: 43200 },
        GOOD: { humanLabel: '1d', intervalDurationSeconds: 86400 },
        EASY: { humanLabel: '4d', intervalDurationSeconds: 345600 },
      },
    },
  ],
};

const mockDeckDetail: DeckDetailView = {
  deck: mockDecks[0],
  cards: [
    {
      cardId: 'c1111111-1111-4111-8111-111111111001',
      position: 1,
      englishWord: 'negotiate',
      ipa: 'nɪˈɡoʊ.ʃi.eɪt',
      partOfSpeech: 'v.',
      vietnameseMeaning: 'đàm phán, thương lượng',
      exampleSentenceEn: 'The team will negotiate the final contract terms.',
      exampleSentenceVi: 'Đội ngũ sẽ đàm phán các điều khoản hợp đồng cuối cùng.',
      toeicTip: 'Thường đi với giới từ with hoặc for.',
      state: 'REVIEW',
      intervalDays: 1,
      repetitions: 1,
      easeFactor: 2.5,
      dueAt: '2026-11-30T00:00:00Z',
      isDueNow: true,
      version: 1,
    },
    {
      cardId: 'c1111111-1111-4111-8111-111111111002',
      position: 2,
      englishWord: 'obligated',
      ipa: 'ˈɑː.blɪ.ɡeɪ.tɪd',
      partOfSpeech: 'adj.',
      vietnameseMeaning: 'có nghĩa vụ, bắt buộc',
      exampleSentenceEn: 'The contractor is obligated to finish on schedule.',
      exampleSentenceVi: 'Nhà thầu có nghĩa vụ hoàn thành đúng tiến độ.',
      toeicTip: 'Cấu trúc be obligated to do something.',
      state: 'NEW',
      intervalDays: 0,
      repetitions: 0,
      easeFactor: 2.5,
      dueAt: null,
      isDueNow: false,
      version: 0,
    },
  ],
};

const studyLearnerId = '11111111-1111-1111-1111-111111111111';
let activeStudyLearnerId = studyLearnerId;

const studyReviewResponse: SubmitReviewResponse = {
  reviewId: 'rev-ok',
  requestId: 'req-ok',
  cardId: mockStudyQueue.cards[0].cardId,
  rating: 'GOOD',
  previousState: 'NEW',
  newState: 'REVIEW',
  intervalDays: 1,
  intervalDurationSeconds: 86400,
  humanIntervalLabel: '1 ngày',
  easeFactor: 2.5,
  repetitions: 1,
  dueAt: '2026-11-30T00:00:00Z',
  reviewedAt: '2026-11-29T00:00:00Z',
  version: 1,
  idempotentReplay: false,
};

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

function renderMountedStudy(queryClient: QueryClient, initial = '', destination = '') {
  const studyPath = '/learner/vocabulary/study';
  function StudyRoute() {
    const navigate = useNavigate();
    return (
      <>
        <button onClick={() => navigate(studyPath + destination)}>Đổi phiên</button>
        <FlashcardStudyPage />
      </>
    );
  }
  const tree = () => (
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[studyPath + initial]}>
        <Routes>
          <Route path={studyPath} element={<StudyRoute />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
  const view = render(tree());
  return { rerenderMountedStudy: () => view.rerender(tree()) };
}

function rateGood() {
  fireEvent.click(screen.getByTestId('reveal-answer-button'));
  fireEvent.click(screen.getByTestId('rate-good-button'));
}

describe('Wave 9C — Vocabulary Frontend Regression Suite', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    activeStudyLearnerId = studyLearnerId;
    vi.clearAllMocks();
  });

  // Test 1: Navigation & Sidebar Integration
  it('VOCAB-FE-01: renders Vocabulary sidebar item in LearnerLayout and CTA in LearnerDashboardPage', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/interaction/learner/overview')) {
        return Promise.resolve({ completedCount: 0, averageScore: 0, recentActivities: [] });
      }
      if (path.includes('/ms/v1/assessment/attempts/in-progress')) {
        return Promise.resolve(null);
      }
      if (path.includes('/ms/v1/content/quizzes')) {
        return Promise.resolve([]);
      }
      return Promise.resolve({});
    });

    const queryClient = createTestQueryClient();
    const { unmount } = render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/dashboard']}>
          <LearnerLayout />
        </MemoryRouter>
      </QueryClientProvider>
    );

    // Sidebar item must be present
    expect(screen.getByText('Từ vựng Flashcards')).toBeInTheDocument();
    unmount();

    // Render Dashboard to verify CTA
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/dashboard']}>
          <LearnerDashboardPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('Từ vựng Flashcards')).toBeInTheDocument();
    });
  });

  // Test 2: Library Page - Success & Metrics Rendering
  it('VOCAB-FE-02: VocabularyLibraryPage renders real metrics, 5 decks, and review history', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path === '/ms/v1/vocabulary/progress/me') {
        return Promise.resolve(mockProgress);
      }
      if (path === '/ms/v1/vocabulary/decks') {
        return Promise.resolve(mockDecks);
      }
      if (path.includes('/ms/v1/vocabulary/reviews/history')) {
        return Promise.resolve(mockHistory);
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary']}>
          <VocabularyLibraryPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    // Wait for metrics to load
    await waitFor(() => {
      expect(screen.getByText('100')).toBeInTheDocument();
    });

    // Real metrics
    expect(screen.getByText('100')).toBeInTheDocument(); // totalCards
    expect(screen.getByText('60')).toBeInTheDocument(); // newCards
    expect(screen.getAllByText('15').length).toBeGreaterThan(0); // learningCards
    expect(screen.getByText('25')).toBeInTheDocument(); // reviewCards
    expect(screen.getByText('12')).toBeInTheDocument(); // longTermCards
    expect(screen.getByText('88%')).toBeInTheDocument(); // recallRatingRatePercent

    // 5 Decks rendered
    expect(screen.getAllByText('Business & Contracts').length).toBeGreaterThan(0);
    expect(screen.getByText('Office & Operations')).toBeInTheDocument();
    expect(screen.getByText('Travel & Hospitality')).toBeInTheDocument();
    expect(screen.getByText('Shopping & Logistics')).toBeInTheDocument();
    expect(screen.getByText('Finance & Banking')).toBeInTheDocument();

    // History item rendered
    expect(screen.getByText('negotiate')).toBeInTheDocument();
  });

  // Test 3: Library Page - Null recall rating rate shows em dash instead of 0% or 100%
  it('VOCAB-FE-03: VocabularyLibraryPage renders em dash when recallRatingRatePercent is null', async () => {
    const progressNoReviews = { ...mockProgress, recallRatingRatePercent: null };
    mockedApiRequest.mockImplementation((path) => {
      if (path === '/ms/v1/vocabulary/progress/me') {
        return Promise.resolve(progressNoReviews);
      }
      if (path === '/ms/v1/vocabulary/decks') {
        return Promise.resolve(mockDecks);
      }
      if (path.includes('/ms/v1/vocabulary/reviews/history')) {
        return Promise.resolve({ items: [], total: 0, page: 0, size: 10 });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary']}>
          <VocabularyLibraryPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('Business & Contracts')).toBeInTheDocument();
    });

    // Should display em dash for recall rate
    const dashes = screen.getAllByText('—');
    expect(dashes.length).toBeGreaterThan(0);
  });

  // Test 4: Library Page - Error State & Retry
  it('VOCAB-FE-04: VocabularyLibraryPage renders error banner when API fails and supports refetch', async () => {
    mockedApiRequest.mockRejectedValue(new Error('Network error'));

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary']}>
          <VocabularyLibraryPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('Không thể đồng bộ dữ liệu từ vựng')).toBeInTheDocument();
    });

    expect(screen.getByRole('button', { name: /Thử lại/i })).toBeInTheDocument();
  });

  // Test 5: Deck Detail Page - Real DTO and Ordered Flashcards List
  it('VOCAB-FE-05: VocabularyDeckDetailPage renders deck info, state counters, and ordered cards table', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/decks/a1111111-1111-4111-8111-111111111101')) {
        return Promise.resolve(mockDeckDetail);
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/decks/a1111111-1111-4111-8111-111111111101']}>
          <Routes>
            <Route path="/learner/vocabulary/decks/:deckId" element={<VocabularyDeckDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('Business & Contracts')).toBeInTheDocument();
    });

    expect(screen.getByText(/Từ vựng đàm phán hợp đồng thương mại/)).toBeInTheDocument();
    expect(screen.getByText('negotiate')).toBeInTheDocument();
    expect(screen.getByText('obligated')).toBeInTheDocument();
    expect(screen.getByText(/Bắt đầu học bộ thẻ này/)).toBeInTheDocument();
    expect(screen.getByText(/Luyện tập tự do/)).toBeInTheDocument();
  });

  // Test 6: Deck Detail Page - Unknown Deck Not Found State
  it('VOCAB-FE-06: VocabularyDeckDetailPage renders not-found state when deck does not exist', async () => {
    mockedApiRequest.mockRejectedValue(new ApiError(404, 'Deck not found'));

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/decks/non-existent-id']}>
          <Routes>
            <Route path="/learner/vocabulary/decks/:deckId" element={<VocabularyDeckDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('Không tìm thấy bộ từ vựng')).toBeInTheDocument();
    });
  });

  // Test 7: Flashcard Study Page - Reveal & Rating Buttons Availability
  it('VOCAB-FE-07: FlashcardStudyPage front face hides ratings until revealed with actual interval previews', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Rating buttons MUST NOT be in the document before reveal
    expect(screen.queryByTestId('rate-good-button')).not.toBeInTheDocument();
    expect(screen.queryByTestId('rate-again-button')).not.toBeInTheDocument();

    // Click reveal button
    const revealBtn = screen.getByTestId('reveal-answer-button');
    fireEvent.click(revealBtn);

    // Rating buttons now visible with actual API interval previews
    expect(screen.getByTestId('rate-again-button')).toBeInTheDocument();
    expect(screen.getByText(/10m/)).toBeInTheDocument(); // AGAIN interval preview
    expect(screen.getByText(/12h/)).toBeInTheDocument(); // HARD interval preview
    expect(screen.getByText(/1d/)).toBeInTheDocument(); // GOOD interval preview
    expect(screen.getByText(/4d/)).toBeInTheDocument(); // EASY interval preview
    expect(screen.getByText('đàm phán, thương lượng')).toBeInTheDocument();
  });

  // Test 8: Fast Double-Click Protection & Single Submission
  it('VOCAB-FE-08: FlashcardStudyPage protects against rapid double-clicks and sends expectedVersion', async () => {
    let submitCallCount = 0;
    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        submitCallCount++;
        const parsedBody = JSON.parse(options.body as string);
        expect(parsedBody.expectedVersion).toBe(1); // expectedVersion from queue item
        expect(parsedBody.cardId).toBe('c1111111-1111-4111-8111-111111111001');
        expect(parsedBody.rating).toBe('GOOD');

        const resp: SubmitReviewResponse = {
          reviewId: 'r1111111-1111-4111-8111-111111111001',
          requestId: parsedBody.requestId,
          cardId: parsedBody.cardId,
          rating: 'GOOD',
          previousState: 'REVIEW',
          newState: 'REVIEW',
          intervalDays: 2,
          intervalDurationSeconds: 172800,
          humanIntervalLabel: '2d',
          easeFactor: 2.5,
          repetitions: 2,
          dueAt: '2026-12-01T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 2,
          idempotentReplay: false,
        };
        return new Promise((resolve) => setTimeout(() => resolve(resp), 50));
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));

    const goodBtn = screen.getByTestId('rate-good-button');
    // Rapid double-clicks
    fireEvent.click(goodBtn);
    fireEvent.click(goodBtn);

    // Only one submission call must be dispatched
    expect(submitCallCount).toBe(1);

    // Advances to card 2 after resolution
    await waitFor(() => {
      expect(screen.getByText('obligated')).toBeInTheDocument();
    });
  });

  // Test 9: Network Error Retry Retains Exact Request ID
  it('VOCAB-FE-09: FlashcardStudyPage retains exact requestId on network failure for retry', async () => {
    const capturedRequestIds: string[] = [];
    let shouldFail = true;

    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        const body = JSON.parse(options.body as string);
        capturedRequestIds.push(body.requestId);
        if (shouldFail) {
          shouldFail = false;
          return Promise.reject(new Error('Network disconnected'));
        }
        return Promise.resolve({
          reviewId: 'r1',
          requestId: body.requestId,
          cardId: body.cardId,
          rating: body.rating,
          previousState: 'REVIEW',
          newState: 'REVIEW',
          intervalDays: 2,
          intervalDurationSeconds: 172800,
          humanIntervalLabel: '2d',
          easeFactor: 2.5,
          repetitions: 2,
          dueAt: '2026-12-01T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 2,
          idempotentReplay: false,
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    // Network error alert shown with retry button
    await waitFor(() => {
      expect(screen.getByText(/Lỗi mạng khi lưu kết quả ôn tập/)).toBeInTheDocument();
    });

    const retryBtn = screen.getByRole('button', { name: /Gửi lại kết quả/i });
    fireEvent.click(retryBtn);

    await waitFor(() => {
      expect(screen.getByText('obligated')).toBeInTheDocument();
    });

    // BOTH submissions must have the IDENTICAL requestId!
    expect(capturedRequestIds.length).toBe(2);
    expect(capturedRequestIds[0]).toBe(capturedRequestIds[1]);
  });

  // Test 10: Idempotent Replay Deduplication
  it('VOCAB-FE-10: FlashcardStudyPage handles idempotentReplay: true without double-counting reviews', async () => {
    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve({
          generatedAt: '2026-11-29T00:00:00Z',
          dueCountTotal: 1,
          newCountTotal: 0,
          cards: [mockStudyQueue.cards[0]], // Single card
        });
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        const body = JSON.parse(options.body as string);
        return Promise.resolve({
          reviewId: 'r1',
          requestId: body.requestId,
          cardId: body.cardId,
          rating: 'GOOD',
          previousState: 'REVIEW',
          newState: 'REVIEW',
          intervalDays: 1,
          intervalDurationSeconds: 86400,
          humanIntervalLabel: '1d',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-11-30T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 2,
          idempotentReplay: true, // Server replay
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    // Session finishes and shows summary
    await waitFor(() => {
      expect(screen.getByText('Hoàn thành phiên học!')).toBeInTheDocument();
    });

    // Only 1 review counted
    expect(screen.getByText('1')).toBeInTheDocument(); // Total reviewed: 1
    expect(screen.getByText('100%')).toBeInTheDocument(); // Recall rate
  });

  // Test 11: HTTP 409 STALE_VERSION Conflict Handling
  it('VOCAB-FE-11: FlashcardStudyPage handles 409 STALE_VERSION by alerting user and offering reload', async () => {
    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        return Promise.reject(new ApiError(409, 'Version conflict', { code: 'STALE_VERSION' }));
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    await waitFor(() => {
      expect(screen.getByText(/Thẻ đã được cập nhật từ phiên khác/)).toBeInTheDocument();
    });

    expect(screen.getByRole('button', { name: /Tải lại danh sách học/i })).toBeInTheDocument();
  });

  // Test 12: HTTP 409 CARD_NOT_DUE Conflict Handling
  it('VOCAB-FE-12: FlashcardStudyPage handles 409 CARD_NOT_DUE with explanation and preview link', async () => {
    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        return Promise.reject(new ApiError(409, 'Card not due', { code: 'CARD_NOT_DUE' }));
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    await waitFor(() => {
      expect(screen.getByText(/Thẻ này chưa đến hạn ôn tập/)).toBeInTheDocument();
    });

    expect(screen.getByRole('button', { name: /Luyện tập tự do/i })).toBeInTheDocument();
  });

  // Test 13: Keyboard Shortcut Safety
  it('VOCAB-FE-13: FlashcardStudyPage supports keyboard Space/Enter to reveal and 1-4 to rate', async () => {
    let submittedRating: string | null = null;
    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path === '/ms/v1/vocabulary/reviews' && options?.method === 'POST') {
        const body = JSON.parse(options.body as string);
        submittedRating = body.rating;
        return Promise.resolve({
          reviewId: 'r1',
          requestId: body.requestId,
          cardId: body.cardId,
          rating: body.rating,
          previousState: 'REVIEW',
          newState: 'REVIEW',
          intervalDays: 1,
          intervalDurationSeconds: 86400,
          humanIntervalLabel: '1d',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-11-30T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 2,
          idempotentReplay: false,
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Pressing '3' before reveal MUST DO NOTHING
    fireEvent.keyDown(window, { key: '3' });
    expect(submittedRating).toBeNull();

    // Pressing Space reveals card
    fireEvent.keyDown(window, { key: ' ' });

    await waitFor(() => {
      expect(screen.getByTestId('rate-good-button')).toBeInTheDocument();
    });

    // Pressing '3' after reveal dispatches GOOD
    fireEvent.keyDown(window, { key: '3' });

    await waitFor(() => {
      expect(submittedRating).toBe('GOOD');
    });
  });

  // Test 14: Voluntary Practice Preview Mode Never Calls POST /reviews
  it('VOCAB-FE-14: FlashcardPreviewPage allows non-mutating voluntary practice and never calls POST /reviews', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/decks/a1111111-1111-4111-8111-111111111101')) {
        return Promise.resolve(mockDeckDetail);
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/preview/a1111111-1111-4111-8111-111111111101']}>
          <Routes>
            <Route path="/learner/vocabulary/preview/:deckId" element={<FlashcardPreviewPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    expect(screen.getByText('Luyện tập tự do')).toBeInTheDocument();
    expect(screen.getByText(/không thay đổi lịch ôn tập/i)).toBeInTheDocument();

    // Flip card
    const flipBtn = screen.getByRole('button', { name: /Xem đáp án/i });
    fireEvent.click(flipBtn);
    expect(screen.getByText('đàm phán, thương lượng')).toBeInTheDocument();

    // Next card
    const nextBtn = screen.getByTestId('preview-next-button');
    fireEvent.click(nextBtn);
    expect(screen.getByText('obligated')).toBeInTheDocument();

    // Confirm NO POST requests were made
    const postCalls = mockedApiRequest.mock.calls.filter((call) => call[1]?.method === 'POST');
    expect(postCalls.length).toBe(0);
  });

  // Test 15: Restart session does not reuse stale cached queue
  it('VOCAB-FE-15: restart session refetches the queue and does not reuse stale cards', async () => {
    let queueFetchCount = 0;
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueFetchCount++;
        if (queueFetchCount === 1) {
          return Promise.resolve(mockStudyQueue);
        }
        // Second fetch returns updated batch
        return Promise.resolve({
          ...mockStudyQueue,
          cards: [
            {
              ...mockStudyQueue.cards[0],
              cardId: 'c1111111-1111-4111-8111-111111111003',
              englishWord: 'freshWord',
            },
          ],
        });
      }
      if (path.includes('/ms/v1/vocabulary/reviews')) {
        return Promise.resolve({
          reviewId: 'rev-1',
          requestId: 'req-1',
          cardId: 'c1111111-1111-4111-8111-111111111001',
          rating: 'GOOD',
          previousState: 'NEW',
          newState: 'REVIEW',
          intervalDays: 1,
          intervalDurationSeconds: 86400,
          humanIntervalLabel: '1 ngày',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-11-30T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 1,
          idempotentReplay: false,
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Complete all cards in session to reach summary
    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    await waitFor(() => {
      expect(screen.getByText('obligated')).toBeInTheDocument();
    });
    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    await waitFor(() => {
      expect(screen.getByText(/Hoàn thành phiên học!/i)).toBeInTheDocument();
    });

    // Click restart session button
    const restartBtn = screen.getByRole('button', { name: /Học tiếp batch 20 thẻ khác/i });
    fireEvent.click(restartBtn);

    // Verify fresh card from second fetch is rendered
    await waitFor(() => {
      expect(screen.getByText('freshWord')).toBeInTheDocument();
    });
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
  });

  // Test 16: Refetch failure handles error without re-freezing stale cards, settles to error state
  it('VOCAB-FE-16: restart failure hides cached cards and Thử lại loads a fresh queue', async () => {
    let queueFetchCount = 0;
    const retryQueue = deferred<StudyQueueView>();
    let retryRequested = false;
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        if (retryRequested) return retryQueue.promise;
        queueFetchCount++;
        if (queueFetchCount === 1) {
          // Return a single card in queue
          return Promise.resolve({
            ...mockStudyQueue,
            cards: [mockStudyQueue.cards[0]],
          });
        }
        return Promise.reject(new Error('Network error on refetch'));
      }
      if (path.includes('/ms/v1/vocabulary/reviews')) {
        return Promise.resolve({
          reviewId: 'rev-ok',
          requestId: 'req-ok',
          cardId: 'c1111111-1111-4111-8111-111111111001',
          rating: 'GOOD',
          previousState: 'NEW',
          newState: 'REVIEW',
          intervalDays: 1,
          intervalDurationSeconds: 86400,
          humanIntervalLabel: '1 ngày',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-11-30T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 1,
          idempotentReplay: false,
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Reach finish with single card
    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));
    await waitFor(() => expect(screen.getByText(/Hoàn thành phiên học!/i)).toBeInTheDocument());

    // Restart triggers error on second fetch
    const restartBtn = screen.getByRole('button', { name: /Học tiếp batch 20 thẻ khác/i });
    fireEvent.click(restartBtn);

    // Wait for refetch to settle completely to error view
    await waitFor(() => {
      expect(screen.getByTestId('flashcard-study-error')).toBeInTheDocument();
      expect(screen.getByText(/Không thể tải danh sách thẻ cần học/i)).toBeInTheDocument();
    });

    // Stale cards must NOT be displayed
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
    retryRequested = true;
    fireEvent.click(screen.getByRole('button', { name: 'Thử lại' }));
    expect(screen.getByTestId('flashcard-study-loading')).toBeInTheDocument();
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
    retryQueue.resolve({ ...mockStudyQueue, cards: [mockStudyQueue.cards[1]] });
    expect(await screen.findByText('obligated')).toBeInTheDocument();
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
  });

  // Test 17: Network failure locks out alternative ratings and retains exact original payload
  it('VOCAB-FE-17: network failure locks other ratings and retains exact payload for retry', async () => {
    let postCount = 0;
    const capturedPayloads: Array<{
      requestId: string;
      cardId: string;
      rating: string;
      expectedVersion: number;
    }> = [];

    mockedApiRequest.mockImplementation((path, options) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        return Promise.resolve(mockStudyQueue);
      }
      if (path.includes('/ms/v1/vocabulary/reviews')) {
        postCount++;
        capturedPayloads.push(JSON.parse(options?.body as string));
        if (postCount === 1) {
          return Promise.reject(new ApiError(503, 'Network timeout'));
        }
        return Promise.resolve({
          reviewId: 'rev-success',
          requestId: capturedPayloads[0].requestId,
          cardId: capturedPayloads[0].cardId,
          rating: capturedPayloads[0].rating,
          previousState: 'NEW',
          newState: 'REVIEW',
          intervalDays: 1,
          intervalDurationSeconds: 86400,
          humanIntervalLabel: '1 ngày',
          easeFactor: 2.5,
          repetitions: 1,
          dueAt: '2026-11-30T00:00:00Z',
          reviewedAt: '2026-11-29T00:00:00Z',
          version: 1,
          idempotentReplay: false,
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByTestId('reveal-answer-button'));
    fireEvent.click(screen.getByTestId('rate-good-button'));

    // Network alert appears
    await waitFor(() => {
      expect(screen.getByText(/Mất kết nối hoặc phản hồi chậm/i)).toBeInTheDocument();
    });

    // Check that other rating buttons are DISABLED
    const againBtn = screen.getByTestId('rate-again-button');
    const hardBtn = screen.getByTestId('rate-hard-button');
    const easyBtn = screen.getByTestId('rate-easy-button');
    const goodBtn = screen.getByTestId('rate-good-button');

    expect(againBtn).toBeDisabled();
    expect(hardBtn).toBeDisabled();
    expect(easyBtn).toBeDisabled();
    expect(goodBtn).not.toBeDisabled();

    // Clicking alternative rating via keyboard is ignored
    fireEvent.keyDown(window, { key: '1' });
    expect(postCount).toBe(1);

    // Clicking Good or Retry retries with EXACT same requestId and payload
    fireEvent.click(goodBtn);

    await waitFor(() => {
      expect(screen.getByText('obligated')).toBeInTheDocument();
    });

    expect(postCount).toBe(2);
    expect(capturedPayloads[1].requestId).toBe(capturedPayloads[0].requestId);
    expect(capturedPayloads[1].cardId).toBe(capturedPayloads[0].cardId);
    expect(capturedPayloads[1].rating).toBe(capturedPayloads[0].rating);
    expect(capturedPayloads[1].expectedVersion).toBe(capturedPayloads[0].expectedVersion);
  });

  // Test 18: Preview resets index and flipped state on deck switch within same mounted component
  it('VOCAB-FE-18: FlashcardPreviewPage resets index and flipped face on deck change', async () => {
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/decks/deck-1')) {
        return Promise.resolve(mockDeckDetail);
      }
      if (path.includes('/ms/v1/vocabulary/decks/deck-2')) {
        return Promise.resolve({
          ...mockDeckDetail,
          deck: {
            ...mockDeckDetail.deck,
            deckId: 'deck-2',
            title: 'Office Operations',
          },
          cards: [
            {
              cardId: 'c2222222-2222-4222-8222-222222222001',
              position: 1,
              englishWord: 'stationery',
              ipa: 'ˈsteɪ.ʃən.er.i',
              partOfSpeech: 'n.',
              vietnameseMeaning: 'văn phòng phẩm',
              exampleSentenceEn: 'Order more paper.',
              exampleSentenceVi: 'Đặt thêm giấy.',
              toeicTip: null,
              state: 'NEW',
              intervalDays: 0,
              repetitions: 0,
              easeFactor: 2.5,
              dueAt: null,
              isDueNow: false,
              version: 0,
            },
          ],
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    function TestRouter() {
      const navigate = useNavigate();
      return (
        <div>
          <button data-testid="goto-deck-2" onClick={() => navigate('/learner/vocabulary/preview/deck-2')}>
            Go Deck 2
          </button>
          <Routes>
            <Route path="/learner/vocabulary/preview/:deckId" element={<FlashcardPreviewPage />} />
          </Routes>
        </div>
      );
    }

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/preview/deck-1']}>
          <TestRouter />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Advance to card 2 and flip
    fireEvent.click(screen.getByTestId('preview-next-button'));
    await waitFor(() => expect(screen.getByText('obligated')).toBeInTheDocument());
    fireEvent.click(screen.getByRole('button', { name: /Xem đáp án/i }));
    expect(screen.getByText('có nghĩa vụ, bắt buộc')).toBeInTheDocument();

    // Now navigate to deck-2 within the same mounted router/component
    fireEvent.click(screen.getByTestId('goto-deck-2'));

    // Must reset to first card and front face (showing English word, answer hidden)
    await waitFor(() => {
      expect(screen.getByText('stationery')).toBeInTheDocument();
    });
    expect(screen.queryByText('văn phòng phẩm')).not.toBeInTheDocument();
  });

  // Test 19: Background refetch settles on server with new data, but does not mutate active frozen batch
  it('VOCAB-FE-19: background query refetch does not mutate active frozen study batch', async () => {
    let queueCallCount = 0;
    mockedApiRequest.mockImplementation((path) => {
      if (path.includes('/ms/v1/vocabulary/reviews/queue')) {
        queueCallCount++;
        if (queueCallCount === 1) {
          return Promise.resolve(mockStudyQueue);
        }
        // Background refetch returns different cards
        return Promise.resolve({
          ...mockStudyQueue,
          cards: [
            {
              ...mockStudyQueue.cards[0],
              englishWord: 'mutatedCardWord',
            },
          ],
        });
      }
      return Promise.reject(new Error(`Unhandled path: ${path}`));
    });

    const queryClient = createTestQueryClient();
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/vocabulary/study']}>
          <FlashcardStudyPage />
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => {
      expect(screen.getByText('negotiate')).toBeInTheDocument();
    });

    // Trigger refetch and await its settlement
    await queryClient.refetchQueries({ queryKey: ['vocabulary-study-queue'] });

    // Verify background query data was indeed updated to the new batch
    const updatedCache = queryClient.getQueryData<StudyQueueView>(['vocabulary-study-queue', '11111111-1111-1111-1111-111111111111', undefined]);
    expect(updatedCache?.cards[0]?.englishWord).toBe('mutatedCardWord');

    // Active screen MUST still show 'negotiate' because frozenCards is isolated
    expect(screen.getByText('negotiate')).toBeInTheDocument();
    expect(screen.queryByText('mutatedCardWord')).not.toBeInTheDocument();
  });

  // Test 20: F-01 remount within staleTime uses fresh queue if invalidated after review
  it.each([
    ['global → deck', '', '?deckId=deck-222'],
    ['deck → global', '?deckId=deck-222', ''],
  ])('VOCAB-FE-20: %s invalidates both queues and waits for fresh data', async (_label, current, destination) => {
    const destinationQueue = deferred<StudyQueueView>();
    const learner = studyLearnerId;
    const currentKey = ['vocabulary-study-queue', learner, current ? 'deck-222' : undefined];
    const destinationKey = ['vocabulary-study-queue', learner, destination ? 'deck-222' : undefined];
    const otherUserKey = ['vocabulary-study-queue', 'other-user', 'deck-222'];
    const queryClient = createTestQueryClient();
    const cachedQueue = { ...mockStudyQueue, cards: [mockStudyQueue.cards[0]] };
    queryClient.setQueryDefaults(['vocabulary-study-queue'], { gcTime: 300_000, staleTime: 60_000 });
    queryClient.setQueryData(destinationKey, cachedQueue);
    queryClient.setQueryData(otherUserKey, cachedQueue);
    mockedApiRequest.mockImplementation((path, options) => {
      if (options?.method === 'POST') return Promise.resolve(studyReviewResponse);
      return path.includes('deckId=') === Boolean(current)
        ? Promise.resolve(cachedQueue)
        : destinationQueue.promise;
    });

    renderMountedStudy(queryClient, current, destination);
    await screen.findByText('negotiate');
    expect(queryClient.getQueryData(currentKey)).toEqual(cachedQueue);
    expect(queryClient.getQueryCache().find({ queryKey: destinationKey })?.isStaleByTime(60_000)).toBe(false);
    rateGood();
    await screen.findByTestId('flashcard-study-summary');
    expect(queryClient.getQueryState(destinationKey)?.isInvalidated).toBe(true);
    expect(queryClient.getQueryState(otherUserKey)?.isInvalidated).toBe(false);

    fireEvent.click(screen.getByRole('button', { name: 'Đổi phiên' }));
    expect(screen.getByTestId('flashcard-study-loading')).toBeInTheDocument();
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
    destinationQueue.resolve({ ...mockStudyQueue, cards: [mockStudyQueue.cards[1]] });
    expect(await screen.findByText('obligated')).toBeInTheDocument();
    expect(screen.queryByText('negotiate')).not.toBeInTheDocument();
  });

  it.each(['success', 'failure', 'account switch'] as const)(
    'VOCAB-FE-21: late POST %s preserves the new mounted session’s index, summary, payload and lock',
    async (outcome) => {
      const oldReview = deferred<SubmitReviewResponse>();
      const newReview = deferred<SubmitReviewResponse>();
      const submit = vi.fn()
        .mockReturnValueOnce(oldReview.promise)
        .mockReturnValueOnce(newReview.promise)
        .mockResolvedValueOnce({ ...studyReviewResponse, rating: 'EASY', idempotentReplay: true });
      mockedApiRequest.mockImplementation((path, options) => {
        if (options?.method === 'POST') return submit(JSON.parse(String(options.body)));
        return Promise.resolve({
          ...mockStudyQueue,
          cards: [mockStudyQueue.cards[path.includes('deckId=') || activeStudyLearnerId !== studyLearnerId ? 1 : 0]],
        });
      });
      const queryClient = createTestQueryClient();
      const oldDeckKey = ['vocabulary-study-queue', studyLearnerId, 'inactive-deck'];
      const otherAccount = '22222222-2222-2222-2222-222222222222';
      const newGlobalKey = ['vocabulary-study-queue', otherAccount, undefined];
      queryClient.setQueryDefaults(['vocabulary-study-queue'], { gcTime: 300_000 });
      queryClient.setQueryData(oldDeckKey, mockStudyQueue);
      const study = renderMountedStudy(queryClient, '', '?deckId=deck-222');

      await screen.findByText('negotiate');
      rateGood();
      expect(submit).toHaveBeenCalledTimes(1);
      if (outcome === 'account switch') {
        activeStudyLearnerId = otherAccount;
        study.rerenderMountedStudy();
      } else {
        fireEvent.click(screen.getByRole('button', { name: 'Đổi phiên' }));
      }
      await screen.findByText('obligated');
      fireEvent.click(screen.getByTestId('reveal-answer-button'));
      fireEvent.click(screen.getByTestId('rate-easy-button'));
      const newPayload = submit.mock.calls[1][0];
      expect(newPayload).toMatchObject({ cardId: mockStudyQueue.cards[1].cardId, rating: 'EASY' });

      await act(async () => {
        if (outcome === 'failure') oldReview.reject(new ApiError(403, 'Lỗi của phiên cũ'));
        else oldReview.resolve(studyReviewResponse);
      });
      expect(screen.queryByText('Lỗi của phiên cũ')).not.toBeInTheDocument();
      expect(screen.getByText('obligated')).toBeInTheDocument();
      expect(screen.getByText('1 / 1 thẻ (0%)')).toBeInTheDocument();
      expect(screen.queryByTestId('flashcard-study-summary')).not.toBeInTheDocument();
      expect(screen.getByTestId('rate-easy-button')).toBeDisabled();
      fireEvent.keyDown(window, { key: '4' });
      expect(submit).toHaveBeenCalledTimes(2);
      expect(queryClient.getQueryState(oldDeckKey)?.isInvalidated).toBe(outcome !== 'failure');
      if (outcome === 'account switch') {
        expect(queryClient.getQueryState(newGlobalKey)?.isInvalidated).toBe(false);
      }

      await act(async () => { newReview.reject(new Error('Mất kết nối')); });
      fireEvent.click(await screen.findByRole('button', { name: /Gửi lại kết quả/i }));
      expect(submit.mock.calls[2][0]).toEqual(newPayload);
      await screen.findByTestId('flashcard-study-summary');
      expect(screen.getByText('1 thẻ')).toBeInTheDocument();
    },
  );

  it.each([
    [400, /Dữ liệu không hợp lệ/],
    [401, /Phiên đăng nhập đã hết hạn/],
    [403, /Không có quyền truy cập/],
    [404, /Không tìm thấy thẻ/],
    [409, /STALE_VERSION/],
  ] as const)('VOCAB-FE-22: initial HTTP %i offers queue recovery', async (status, message) => {
    const messages = { 400: 'Dữ liệu không hợp lệ', 401: 'Unauthorized', 403: 'Không có quyền truy cập', 404: 'Không tìm thấy thẻ', 409: 'STALE_VERSION' };
    const submit = vi.fn().mockRejectedValue(new ApiError(status, messages[status], { code: status === 409 ? 'STALE_VERSION' : undefined }));
    mockedApiRequest.mockImplementation((_path, options) => options?.method === 'POST' ? submit() : Promise.resolve(mockStudyQueue));

    renderMountedStudy(createTestQueryClient());
    await screen.findByText('negotiate');
    rateGood();
    expect((await screen.findAllByText(message)).length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: /Tải lại danh sách học/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Gửi lại kết quả/i })).not.toBeInTheDocument();
    expect(screen.getByTestId('rate-good-button')).toBeDisabled();
    fireEvent.keyDown(window, { key: '3' });
    expect(submit).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['HTTP 408', new ApiError(408, 'Timeout'), /Lỗi mạng/],
    ['HTTP 429', new ApiError(429, 'Rate limit'), /Bạn đang gửi yêu cầu quá nhanh/],
    ['network error', new Error('Connection reset'), /Lỗi mạng/],
    ['HTTP 500', new ApiError(500, 'Internal error'), /Lỗi mạng/],
    ['HTTP 503', new ApiError(503, 'Unavailable'), /Lỗi mạng/],
  ] as const)('VOCAB-FE-22: %s retries the identical payload', async (_label, error, message) => {
    const submit = vi.fn().mockRejectedValueOnce(error).mockResolvedValueOnce(studyReviewResponse);
    mockedApiRequest.mockImplementation((_path, options) =>
      options?.method === 'POST' ? submit(JSON.parse(String(options.body))) : Promise.resolve(mockStudyQueue)
    );

    renderMountedStudy(createTestQueryClient());
    await screen.findByText('negotiate');
    rateGood();
    await screen.findByText(message);
    expect(screen.getByTestId('rate-again-button')).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: /Gửi lại kết quả/i }));
    expect(submit.mock.calls[1][0]).toEqual(submit.mock.calls[0][0]);
    expect(await screen.findByText('obligated')).toBeInTheDocument();
  });

  it.each([400, 401, 403, 404, 409])('VOCAB-FE-22: HTTP %i without a review outcome after an uncertain send preserves exact retry', async (status) => {
    const submit = vi.fn()
      .mockRejectedValueOnce(new Error('Connection reset'))
      .mockRejectedValueOnce(new ApiError(status, 'Yêu cầu bị từ chối'))
      .mockResolvedValueOnce({ ...studyReviewResponse, idempotentReplay: true });
    mockedApiRequest.mockImplementation((_path, options) =>
      options?.method === 'POST' ? submit(JSON.parse(String(options.body))) : Promise.resolve(mockStudyQueue)
    );

    renderMountedStudy(createTestQueryClient());
    await screen.findByText('negotiate');
    rateGood();
    fireEvent.click(await screen.findByRole('button', { name: /Gửi lại kết quả/i }));
    await screen.findByText(/Kết quả lần gửi trước chưa được xác nhận/);
    expect(screen.getByText('negotiate')).toBeInTheDocument();
    expect(screen.getByTestId('rate-easy-button')).toBeDisabled();
    fireEvent.keyDown(window, { key: '4' });
    expect(submit).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: /Gửi lại kết quả/i }));
    expect(submit.mock.calls.map(([payload]) => payload)).toEqual(Array(3).fill(submit.mock.calls[0][0]));
    expect(await screen.findByText('obligated')).toBeInTheDocument();
  });
});
