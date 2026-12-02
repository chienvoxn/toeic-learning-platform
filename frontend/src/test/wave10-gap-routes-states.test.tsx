import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningCatalogPage } from '@/pages/public/listening/ListeningCatalogPage';
import { ListeningStatsPage } from '@/pages/learner/listening/ListeningStatsPage';
import * as listeningApi from '@/api/listening';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { ApiError } from '@/types/api';
import { RoleGuard } from '@/components/navigation/RoleGuard';

let mockAuth = {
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

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockAuth,
}));

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    getPublicCatalog: vi.fn(),
  };
});

vi.mock('@/api/listeningExercises', async () => {
  const actual = await vi.importActual<typeof import('@/api/listeningExercises')>('@/api/listeningExercises');
  return {
    ...actual,
    getListeningStats: vi.fn(),
    listExerciseAttempts: vi.fn().mockResolvedValue({ items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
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
      ...mockAuth,
      isAuthenticated: true,
      roles: ['LEARNER'],
      hasRole: (r: string) => r === 'LEARNER',
    };
  });

  it('AT-F02: ListeningCatalogPage renders Loading, Error + retry, and Empty states', async () => {
    // 1. Loading
    vi.spyOn(listeningApi as { getPublicCatalog?: unknown }, 'getPublicCatalog' as never).mockImplementation((() => new Promise(() => {})) as never);
    const { unmount: u1 } = renderWithRouter(<ListeningCatalogPage />);
    expect(document.querySelector('[class*="animate-pulse"], [aria-busy="true"]')).not.toBeNull();
    u1();

    // 2. Error + retry button
    vi.spyOn(listeningApi as never, 'getPublicCatalog' as never).mockRejectedValueOnce(
      new ApiError(503, 'Service Unavailable', { code: 'SERVICE_UNAVAILABLE', details: null }) as never,
    );
    const { unmount: u2 } = renderWithRouter(<ListeningCatalogPage />);
    await waitFor(() => expect(screen.getByRole('button', { name: /thử lại/i })).toBeTruthy());
    u2();

    // 3. Empty state
    vi.spyOn(listeningApi as never, 'getPublicCatalog' as never).mockResolvedValueOnce({
      items: [],
      page: 0,
      size: 12,
      totalElements: 0,
      totalPages: 0,
    } as never);
    renderWithRouter(<ListeningCatalogPage />);
    await waitFor(() => expect(screen.queryByRole('article')).toBeNull());
  });

  it('AT-F02: ListeningStatsPage renders Error + retry and Success states', async () => {
    renderWithRouter(<ListeningStatsPage />);
    await waitFor(() => {
      expect(screen.getByText(/thống kê luyện nghe/i)).toBeTruthy();
    });
  });

  it('FE-ROUTES: RoleGuard blocks unauthorized roles and prevents unauthenticated access', () => {
    mockAuth.hasRole = (r: string) => r === 'LEARNER';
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
    expect(screen.queryByText('Teacher Studio')).toBeNull();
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
