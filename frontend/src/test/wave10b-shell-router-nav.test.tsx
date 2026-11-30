import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { router } from '@/app/router';
import { LearnerLayout } from '@/layouts/LearnerLayout';
import { ListeningLibraryPage } from '@/pages/learner/listening/ListeningLibraryPage';
import { ListeningNewPage } from '@/pages/learner/listening/ListeningNewPage';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import { apiRequest } from '@/lib/api-client';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => 'mock-jwt',
  setAuthToken: vi.fn(),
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

describe('Wave 10B-3: Listening routes, LearnerLayout navigation & placeholder pages', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(apiRequest).mockResolvedValue({
      planCode: 'FREE',
      dailyLimit: 10,
      usedToday: 0,
    } as never);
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
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/listening']}>
          <Routes>
            <Route path="/learner" element={<LearnerLayout />}>
              <Route path="listening" element={<ListeningLibraryPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    const navLinks = await screen.findAllByRole('link', { name: /Luyện nghe/i });
    expect(navLinks.length).toBeGreaterThanOrEqual(1);
    expect(navLinks[0]).toHaveAttribute('href', '/learner/listening');
    expect(screen.getByText('Đang xây dựng')).toBeInTheDocument();
  });

  it('renders all three listening placeholder pages cleanly', () => {
    const first = render(
      <MemoryRouter>
        <ListeningLibraryPage />
      </MemoryRouter>
    );
    expect(screen.getByText('Luyện nghe')).toBeInTheDocument();
    expect(screen.getByText('Đang xây dựng')).toBeInTheDocument();
    first.unmount();

    const second = render(
      <MemoryRouter>
        <ListeningNewPage />
      </MemoryRouter>
    );
    expect(screen.getByText('Thêm bài luyện nghe mới')).toBeInTheDocument();
    expect(screen.getByText('Đang xây dựng')).toBeInTheDocument();
    second.unmount();

    render(
      <MemoryRouter initialEntries={['/learner/listening/lesson-42']}>
        <Routes>
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
        </Routes>
      </MemoryRouter>
    );
    expect(screen.getByText('Trình phát luyện nghe')).toBeInTheDocument();
    expect(screen.getByText(/lesson-42/)).toBeInTheDocument();
    expect(screen.getByText('Đang xây dựng')).toBeInTheDocument();
  });
});
