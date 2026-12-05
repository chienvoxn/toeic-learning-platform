import { describe, it, expect, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { router } from '@/app/router';
import {
  getLesson,
  getProgress,
  getQuota,
  getTranscript,
  listCatalog,
  listMyLessons,
  listMyProgress,
  listNotes,
  startLessonPlayback,
} from '@/api/listening';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => 'mock-jwt',
  setAuthToken: vi.fn(),
}));

vi.mock('@/api/listening', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/listening')>()),
  getLesson: vi.fn(),
  getProgress: vi.fn(),
  getQuota: vi.fn(),
  getTranscript: vi.fn(),
  listCatalog: vi.fn(),
  listMyLessons: vi.fn(),
  listMyProgress: vi.fn(),
  listNotes: vi.fn(),
  startLessonPlayback: vi.fn(),
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'u-learner',
      email: 'learner@toeic.vn',
      displayName: 'Hoc Vien',
      role: 'LEARNER',
      roles: ['LEARNER'],
    },
    roles: ['LEARNER'],
    permissions: ['listening:private:write'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: (role: string) => role === 'LEARNER',
    hasPermission: () => true,
    logout: vi.fn(),
  }),
}));

function renderLearnerRoute(path: string) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
  const memoryRouter = createMemoryRouter(router.routes.filter((r) => r.path === '/learner'), {
    initialEntries: [path],
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={memoryRouter} />
    </QueryClientProvider>
  );
}

describe('Wave 10B-3: Listening routes, LearnerLayout navigation & learner pages', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(apiRequest).mockResolvedValue({
      planCode: 'FREE',
      dailyLimit: 10,
      usedToday: 0,
    } as never);
    vi.mocked(getQuota).mockResolvedValue({
      tier: 'LEARNER',
      limits: { maxVideos: 3, maxFileBytes: 104_857_600, maxTotalBytes: 314_572_800 },
      usage: { videoCount: 0, usedBytes: 0 },
    });
    const emptyPage = { items: [], total: 0, page: 0, size: 20 };
    vi.mocked(listCatalog).mockResolvedValue(emptyPage);
    vi.mocked(listMyLessons).mockResolvedValue(emptyPage);
    vi.mocked(listMyProgress).mockResolvedValue(emptyPage);
    vi.mocked(getLesson).mockResolvedValue({
      id: 'lesson-42',
      scope: 'PRIVATE',
      status: 'PUBLISHED',
      title: 'Bài nghe mẫu',
      description: null,
      topic: 'OFFICE',
      level: 'BEGINNER',
      source: { type: 'YOUTUBE', youtubeVideoId: 'dQw4w9WgXcQ', embed: false },
      transcript: { available: false, segmentCount: 0 },
      linkedQuiz: null,
      isOwner: true,
      version: 0,
      createdAt: '2026-12-01T00:00:00Z',
      updatedAt: '2026-12-01T00:00:00Z',
      publishedAt: '2026-12-01T00:00:00Z',
    });
    vi.mocked(getProgress).mockRejectedValue(
      new ApiError(404, 'Not found', { code: 'NOT_FOUND', details: null })
    );
    vi.mocked(getTranscript).mockResolvedValue({ version: 0, segments: [] });
    vi.mocked(listNotes).mockResolvedValue([]);
    vi.mocked(startLessonPlayback).mockResolvedValue({
      sourceType: 'YOUTUBE',
      youtube: {
        videoId: 'dQw4w9WgXcQ',
        embed: false,
        watchUrl: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
      },
    });
  });

  it('registers the three listening routes under /learner in router.tsx', () => {
    const learnerRoute = router.routes.find((r) => r.path === '/learner');
    expect(learnerRoute).toBeDefined();

    const childPaths = (learnerRoute?.children ?? []).map((c) => c.path);
    expect(childPaths).toContain('listening');
    expect(childPaths).toContain('listening/new');
    expect(childPaths).toContain('listening/:lessonId');
  });

  it('renders the "Luyện nghe" navigation item pointing to /learner/listening in LearnerLayout', async () => {
    const { container } = renderLearnerRoute('/learner/listening/new');
    await screen.findByRole('heading', { name: 'Thêm bài luyện nghe mới' });

    const navLink = container.querySelector('nav a[href="/learner/listening"]');
    if (!navLink) throw new Error('Missing LearnerLayout link to /learner/listening');
    expect(navLink).toHaveTextContent('Luyện nghe');
    fireEvent.click(navLink);
    expect(await screen.findByRole('heading', { name: 'Thư viện bài nghe' })).toBeInTheDocument();
  });

  it('renders all three listening pages cleanly', async () => {
    const first = renderLearnerRoute('/learner/listening');
    expect(await screen.findByRole('heading', { name: 'Thư viện bài nghe' })).toBeInTheDocument();
    expect(await screen.findByText('Chưa có bài nghe nào được xuất bản.')).toBeInTheDocument();
    first.unmount();

    const second = renderLearnerRoute('/learner/listening/new');
    expect(await screen.findByRole('heading', { name: 'Thêm bài luyện nghe mới' })).toBeInTheDocument();
    expect(await screen.findByText('Hạn mức video MP4 cá nhân')).toBeInTheDocument();
    second.unmount();

    renderLearnerRoute('/learner/listening/lesson-42');
    expect(await screen.findByRole('heading', { name: 'Bài nghe mẫu' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Mở trên YouTube' })).toBeInTheDocument();
    expect(getLesson).toHaveBeenCalledWith('lesson-42');
  });
});
