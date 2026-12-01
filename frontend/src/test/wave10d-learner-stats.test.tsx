import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningStatsPage } from '@/pages/learner/listening/ListeningStatsPage';
import * as exerciseApi from '@/api/listeningExercises';

const mockUseAuth = vi.fn();
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockUseAuth(),
}));

describe('ListeningStatsPage (10D-4a)', () => {
  beforeEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.spyOn(exerciseApi, 'getExerciseHistory').mockResolvedValue({ items: [], total: 0, page: 0, size: 20 });
    mockUseAuth.mockReturnValue({
      isAuthenticated: true,
      user: { userId: 'u1', email: 'learner@test.com' },
    });
  });

  afterEach(() => {
    cleanup();
  });

  it('renders statistics DTO, ascending SVG trend, retention label, and no listening progress', async () => {
    vi.spyOn(exerciseApi, 'getExerciseStats').mockResolvedValue({
      scope: { retainedAttemptsOnly: true, maxSubmittedPerLesson: 50 },
      attemptCount: 3,
      lessonsPracticed: 2,
      averageScorePercent: 80.5,
      trend: [
        {
          attemptId: 'a2',
          lessonId: 'l2',
          lessonTitle: 'Lesson 2',
          scorePercent: 100,
          submittedAt: '2026-12-01T09:00:00Z',
        },
        {
          attemptId: 'a1',
          lessonId: 'l1',
          lessonTitle: 'Lesson 1',
          scorePercent: 60,
          submittedAt: '2026-12-01T08:00:00Z',
        },
      ],
      bestByLesson: [
        {
          lessonId: 'l2',
          lessonTitle: 'Lesson 2',
          bestScorePercent: 100,
          retainedAttempts: 1,
        },
      ],
      byTopic: [{ topic: 'Business', attemptCount: 3, averageScorePercent: 80.5 }],
      byLevel: [{ level: 'UNSPECIFIED', attemptCount: 3, averageScorePercent: 80.5 }],
    });

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <ListeningStatsPage />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('80.5%')).toBeInTheDocument();
    expect(screen.getAllByText(/tính trên các lần làm còn được lưu/i).length).toBeGreaterThan(0);
    const chart = screen.getByRole('img', { name: /Biểu đồ xu hướng điểm số theo thời gian tăng dần/i });
    expect(Array.from(chart.querySelectorAll('title'), (title) => title.textContent)).toEqual([
      expect.stringContaining('Lesson 1: 60%'),
      expect.stringContaining('Lesson 2: 100%'),
    ]);
    expect(screen.getByText(/50 lần\/bài/)).toBeInTheDocument();
    expect(screen.getByText('Business')).toBeInTheDocument();
    expect(screen.getByText(/UNSPECIFIED/)).toBeInTheDocument();
    expect(screen.queryByText(/tiến độ nghe/i)).not.toBeInTheDocument();
  });

  it('renders empty state when averageScorePercent is null', async () => {
    vi.spyOn(exerciseApi, 'getExerciseStats').mockResolvedValue({
      scope: { retainedAttemptsOnly: true, maxSubmittedPerLesson: 50 },
      attemptCount: 0,
      lessonsPracticed: 0,
      averageScorePercent: null,
      trend: [],
      bestByLesson: [],
      byTopic: [],
      byLevel: [],
    });

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <ListeningStatsPage />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(
      await screen.findByText(/Bạn chưa có lần làm bài tập nghe nào được lưu/i),
    ).toBeInTheDocument();
  });
});
