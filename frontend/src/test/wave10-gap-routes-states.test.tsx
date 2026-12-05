import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningLibraryPage } from '@/pages/learner/listening/ListeningLibraryPage';
import { listMyLessons, getQuota } from '@/api/listening';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { ApiError } from '@/types/api';
import { RoleGuard } from '@/components/navigation/RoleGuard';

let mockAuth: {
  user: { userId: string; email: string; displayName: string; role: string; roles: string[] };
  roles: string[];
  permissions: string[];
  isAuthenticated: boolean;
  isLoading: boolean;
  hasRole: (r: string) => boolean;
  hasPermission: () => boolean;
  logout: ReturnType<typeof vi.fn>;
  login: ReturnType<typeof vi.fn>;
  refreshRbac: ReturnType<typeof vi.fn>;
};

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockAuth,
}));

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    listMyLessons: vi.fn(),
    getQuota: vi.fn(),
  };
});

function renderWithRouter(ui: React.ReactElement, initialEntries = ['/']) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={initialEntries}>{ui}</MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('Wave 10 GAP — Routes, 4 States & Errors (AT-F02, FE-ROUTES, FE-ERRORS)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockAuth = {
      user: {
        userId: 'u-1',
        email: 'learner@toeic.vn',
        displayName: 'Learner',
        role: 'LEARNER',
        roles: ['LEARNER'],
      },
      roles: ['LEARNER'],
      permissions: ['listening:private:write'],
      isAuthenticated: true,
      isLoading: false,
      hasRole: (r: string) => r === 'LEARNER',
      hasPermission: () => true,
      logout: vi.fn(),
      login: vi.fn(),
      refreshRbac: vi.fn(),
    };
    vi.mocked(getQuota).mockResolvedValue({
      limits: { maxVideos: 10, maxTotalBytes: 100 * 1024 * 1024 },
      usage: { videoCount: 0, totalBytes: 0 },
    } as never);
  });

  it('AT-F02: ListeningLibraryPage renders Loading, Error + retry, Empty + CTA, and Success with real data', async () => {
    // 1. Loading
    vi.mocked(listMyLessons).mockImplementation(() => new Promise(() => {}));
    const { unmount: u1 } = renderWithRouter(<ListeningLibraryPage />, ['/learner/listening?tab=mine']);
    expect(document.querySelector('[class*="animate-pulse"]')).not.toBeNull();
    u1();

    // 2. Error + retry -> Empty + CTA
    vi.mocked(listMyLessons)
      .mockRejectedValueOnce(new ApiError(503, 'Service Unavailable', { code: 'SERVICE_UNAVAILABLE', details: null }))
      .mockResolvedValueOnce({ items: [], page: 0, size: 12, totalElements: 0, totalPages: 0 } as never);
    const { unmount: u2 } = renderWithRouter(<ListeningLibraryPage />, ['/learner/listening?tab=mine']);
    const retryBtn = await screen.findByRole('button', { name: /thử lại/i });
    fireEvent.click(retryBtn);
    expect(await screen.findByText(/chưa có bài nghe|thêm video/i)).toBeTruthy();
    u2();

    // 3. Success with real lesson item
    vi.mocked(listMyLessons).mockResolvedValueOnce({
      items: [
        {
          id: 'lib-1',
          scope: 'PRIVATE',
          status: 'PUBLISHED',
          title: 'Bài nghe TOEIC Part 3',
          description: 'Luyện tập',
          topic: 'BUSINESS',
          level: 'INTERMEDIATE',
          source: { type: 'YOUTUBE', youtubeVideoId: 'abc', embed: true, reason: null },
          transcript: { available: true, segmentCount: 2 },
          linkedQuiz: null,
          isOwner: true,
          version: 1,
          createdAt: '2026-12-01T00:00:00Z',
          updatedAt: '2026-12-01T00:00:00Z',
          publishedAt: '2026-12-01T00:00:00Z',
        },
      ],
      page: 0,
      size: 12,
      totalElements: 1,
      totalPages: 1,
    } as never);
    renderWithRouter(<ListeningLibraryPage />, ['/learner/listening?tab=mine']);
    expect(await screen.findByText('Bài nghe TOEIC Part 3')).toBeTruthy();
  });

  it('FE-ROUTES: RoleGuard blocks LEARNER and unauthenticated users (redirects to /403), and allows TEACHER', () => {
    // 1. LEARNER -> /403
    mockAuth.hasRole = (r: string) => r === 'LEARNER';
    const { unmount: u1 } = renderWithRouter(
      <Routes>
        <Route
          path="/teacher/listening"
          element={
            <RoleGuard requiredRole="TEACHER">
              <div>Teacher Studio</div>
            </RoleGuard>
          }
        />
        <Route path="/403" element={<div>403 Forbidden</div>} />
      </Routes>,
      ['/teacher/listening'],
    );
    expect(screen.getByText('403 Forbidden')).toBeTruthy();
    expect(screen.queryByText('Teacher Studio')).toBeNull();
    u1();

    // 2. Unauthenticated -> /403
    mockAuth.isAuthenticated = false;
    mockAuth.hasRole = () => false;
    const { unmount: u2 } = renderWithRouter(
      <Routes>
        <Route
          path="/teacher/listening"
          element={
            <RoleGuard requiredRole="TEACHER">
              <div>Teacher Studio</div>
            </RoleGuard>
          }
        />
        <Route path="/403" element={<div>403 Forbidden</div>} />
      </Routes>,
      ['/teacher/listening'],
    );
    expect(screen.getByText('403 Forbidden')).toBeTruthy();
    u2();

    // 3. TEACHER -> allowed
    mockAuth.isAuthenticated = true;
    mockAuth.hasRole = (r: string) => r === 'TEACHER';
    renderWithRouter(
      <Routes>
        <Route
          path="/teacher/listening"
          element={
            <RoleGuard requiredRole="TEACHER">
              <div>Teacher Studio</div>
            </RoleGuard>
          }
        />
        <Route path="/403" element={<div>403 Forbidden</div>} />
      </Routes>,
      ['/teacher/listening'],
    );
    expect(screen.getByText('Teacher Studio')).toBeTruthy();
  });

  it('FE-ERRORS: maps HTTP/domain error codes (401, 403, 404, 410, 429, 503) to non-empty Vietnamese messages', () => {
    const cases = [
      new ApiError(401, 'Unauthorized', { code: 'UNAUTHORIZED', details: null }),
      new ApiError(403, 'Forbidden', { code: 'FORBIDDEN', details: null }),
      new ApiError(404, 'Not Found', { code: 'NOT_FOUND', details: null }),
      new ApiError(410, 'Gone', { code: 'LESSON_UNAVAILABLE', details: null }),
      new ApiError(429, 'Too Many Requests', { code: 'RATE_LIMITED', details: null }),
      new ApiError(503, 'Service Unavailable', { code: 'SERVICE_UNAVAILABLE', details: null }),
    ];

    for (const err of cases) {
      const msg = getListeningErrorMessage(err);
      expect(msg.trim().length).toBeGreaterThan(5);
    }
  });
});
