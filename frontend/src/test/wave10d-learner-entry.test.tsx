import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningCatalogDetailPage } from '@/pages/public/listening/ListeningCatalogDetailPage';
import * as listeningApi from '@/api/listening';
import type { LessonDetail } from '@/types/listening';

const mockUseAuth = vi.fn();
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockUseAuth(),
}));

describe('ListeningCatalogDetailPage exercise entry (10D-4a)', () => {
  beforeEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    mockUseAuth.mockReturnValue({
      isAuthenticated: false,
      isLoading: false,
      user: null,
    });
  });

  afterEach(() => {
    cleanup();
  });

  it('shows "Làm bài tập" link redirecting to login when exercises.available is true', async () => {
    vi.spyOn(listeningApi, 'getLesson').mockResolvedValue({
      lessonId: 'lesson-123',
      title: 'Catalog Lesson',
      exercises: { available: true, questionCount: 5 },
    } as unknown as LessonDetail);

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/listening/lesson-123']}>
          <Routes>
            <Route path="/listening/:lessonId" element={<ListeningCatalogDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const link = await screen.findByRole('link', { name: 'Làm bài tập' });
    expect(link).toHaveAttribute(
      'href',
      `/login?redirect=${encodeURIComponent('/learner/listening/exercises/lesson-123')}`,
    );
  });

  it('hides "Làm bài tập" when exercises.available is false or missing', async () => {
    vi.spyOn(listeningApi, 'getLesson').mockResolvedValue({
      lessonId: 'lesson-456',
      title: 'Catalog Lesson No Quiz',
      exercises: { available: false, questionCount: 0 },
    } as unknown as LessonDetail);

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/listening/lesson-456']}>
          <Routes>
            <Route path="/listening/:lessonId" element={<ListeningCatalogDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByRole('link', { name: 'Đăng nhập' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Làm bài tập' })).not.toBeInTheDocument();
  });
});
