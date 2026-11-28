import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import { MembershipView } from '@/types/membership';
import { LearnerDashboardPage } from '@/pages/learner/LearnerDashboardPage';
import { AdminQuizzesPage } from '@/pages/admin/AdminQuizzesPage';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => 'mock-jwt-token',
  setAuthToken: vi.fn(),
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'test-user-id',
      email: 'tester@toeic.vn',
      displayName: 'Test Operator',
      role: 'ADMIN',
      roles: ['LEARNER', 'ADMIN'],
    },
    roles: ['LEARNER', 'ADMIN'],
    permissions: ['all'],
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

const defaultMembership: MembershipView = {
  userId: 'test-user-id',
  planCode: 'FREE',
  status: 'ACTIVE',
  maxPracticePerDay: 10,
};

describe('Wave 8D Runtime Defects Regression Suite', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
  });

  // =========================================================================
  // DEF-E2E-01 — LearnerDashboardPage: LearningActivity Canonical Contract
  // =========================================================================
  describe('DEF-E2E-01: LearnerDashboardPage Activity Feed', () => {
    it('renders canonical backend LearningActivity payload (eventId, kind, recordedAt) without crashing', async () => {
      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/attempts') return [];
        if (path === '/api/v1/memberships/me') return defaultMembership;
        if (path === '/ms/v1/contents/quizzes') return [];
        if (path === '/api/v1/interactions/activities/me') {
          return [
            {
              eventId: 'evt-11111111-2222-3333-4444-555555555555',
              userId: 'test-user-id',
              attemptId: 'att-1',
              kind: 'ATTEMPT_GRADED',
              recordedAt: '2026-11-28T14:45:10Z',
            },
          ];
        }
        throw new Error(`Unexpected path: ${path}`);
      });

      const client = createTestQueryClient();
      render(
        <QueryClientProvider client={client}>
          <MemoryRouter>
            <LearnerDashboardPage />
          </MemoryRouter>
        </QueryClientProvider>
      );

      expect(await screen.findByText('Hoàn thành & chấm điểm bài thi')).toBeInTheDocument();
      expect(screen.queryByText(/Invalid Date/i)).not.toBeInTheDocument();
    });

    it('safely handles unknown, empty, or undefined kind and invalid recordedAt without throwing', async () => {
      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/attempts') return [];
        if (path === '/api/v1/memberships/me') return defaultMembership;
        if (path === '/ms/v1/contents/quizzes') return [];
        if (path === '/api/v1/interactions/activities/me') {
          return [
            {
              eventId: 'evt-unknown-1',
              userId: 'test-user-id',
              attemptId: 'att-2',
              kind: 'CUSTOM_PRACTICE_EVENT',
              recordedAt: '2026-11-28T15:00:00Z',
            },
            {
              eventId: 'evt-empty-2',
              userId: 'test-user-id',
              attemptId: 'att-3',
              kind: '',
              recordedAt: 'not-a-timestamp',
            },
            {
              eventId: 'evt-undef-3',
              userId: 'test-user-id',
              attemptId: 'att-4',
              kind: undefined,
              recordedAt: '',
            },
          ];
        }
        throw new Error(`Unexpected path: ${path}`);
      });

      const client = createTestQueryClient();
      render(
        <QueryClientProvider client={client}>
          <MemoryRouter>
            <LearnerDashboardPage />
          </MemoryRouter>
        </QueryClientProvider>
      );

      expect(await screen.findByText('CUSTOM PRACTICE EVENT')).toBeInTheDocument();
      const fallbacks = (await screen.findAllByText('Hoạt động học tập')).filter(
        (el) => el.tagName === 'P'
      );
      expect(fallbacks).toHaveLength(2);
      expect(screen.queryByText(/Invalid Date/i)).not.toBeInTheDocument();
    });

    it('preserves empty and error states for activity feed', async () => {
      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/attempts') return [];
        if (path === '/api/v1/memberships/me') return defaultMembership;
        if (path === '/ms/v1/contents/quizzes') return [];
        if (path === '/api/v1/interactions/activities/me') return [];
        throw new Error(`Unexpected path: ${path}`);
      });

      const emptyClient = createTestQueryClient();
      const { unmount } = render(
        <QueryClientProvider client={emptyClient}>
          <MemoryRouter>
            <LearnerDashboardPage />
          </MemoryRouter>
        </QueryClientProvider>
      );

      expect(await screen.findByText('Chưa có hoạt động gần đây')).toBeInTheDocument();
      unmount();

      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/attempts') return [];
        if (path === '/api/v1/memberships/me') return defaultMembership;
        if (path === '/ms/v1/contents/quizzes') return [];
        if (path === '/api/v1/interactions/activities/me') {
          throw new ApiError(500, 'Interaction service unavailable');
        }
        throw new Error(`Unexpected path: ${path}`);
      });

      const errorClient = createTestQueryClient();
      render(
        <QueryClientProvider client={errorClient}>
          <MemoryRouter>
            <LearnerDashboardPage />
          </MemoryRouter>
        </QueryClientProvider>
      );

      expect(await screen.findByText('Không thể tải nhật ký hoạt động lúc này.')).toBeInTheDocument();
    });
  });

  // =========================================================================
  // DEF-E2E-02 — AdminQuizzesPage: Nullable ownerUserId
  // =========================================================================
  describe('DEF-E2E-02: AdminQuizzesPage Nullable ownerUserId', () => {
    it('renders system quizzes (ownerUserId: null) alongside teacher-owned quizzes and preserves moderation controls', async () => {
      const adminQuizzesPayload = {
        quizzes: [
          {
            id: 'sys-1',
            title: 'TOEIC Part 5 - Grammar Basics',
            part: 5,
            premium: false,
            count: 3,
            status: 'PUBLISHED',
            version: 0,
            ownerUserId: null,
          },
          {
            id: 'tch-1',
            title: 'WAVE8D-DEMO Teacher Quiz',
            part: 5,
            premium: false,
            count: 2,
            status: 'PUBLISHED',
            version: 3,
            ownerUserId: '33333333-4444-5555-6666-777777777777',
          },
        ],
        total: 2,
        page: 0,
        size: 20,
      };

      mockedApiRequest.mockImplementation(async (path, options) => {
        if (path.startsWith('/ms/v1/contents/quizzes/admin?')) {
          return adminQuizzesPayload;
        }
        if (path === '/ms/v1/contents/quizzes/admin/tch-1/visibility' && options?.method === 'POST') {
          return {
            ...adminQuizzesPayload.quizzes[1],
            status: 'DRAFT',
            version: 4,
          };
        }
        throw new Error(`Unexpected path: ${path}`);
      });

      const client = createTestQueryClient();
      render(
        <QueryClientProvider client={client}>
          <MemoryRouter>
            <AdminQuizzesPage />
          </MemoryRouter>
        </QueryClientProvider>
      );

      expect(await screen.findByText('TOEIC Part 5 - Grammar Basics')).toBeInTheDocument();
      expect(screen.getByText('WAVE8D-DEMO Teacher Quiz')).toBeInTheDocument();

      // System quiz displays Hệ thống without null UUID tooltip
      const sysOwnerEl = screen.getByText('Tác giả: Hệ thống');
      expect(sysOwnerEl).toBeInTheDocument();
      expect(sysOwnerEl).not.toHaveAttribute('title');
      expect(screen.queryByText(/Owner UUID: null/i)).not.toBeInTheDocument();

      // Teacher quiz retains truncated UUID and full UUID tooltip
      const teacherOwnerEl = screen.getByText('Tác giả: 33333333...');
      expect(teacherOwnerEl).toBeInTheDocument();
      expect(teacherOwnerEl).toHaveAttribute('title', 'Owner UUID: 33333333-4444-5555-6666-777777777777');

      // Moderation controls remain present and functional
      const previewButtons = screen.getAllByRole('button', { name: /Xem trước/i });
      expect(previewButtons).toHaveLength(2);

      const unpublishButtons = screen.getAllByRole('button', { name: /Gỡ xuống \(Ẩn\)/i });
      expect(unpublishButtons).toHaveLength(2);

      fireEvent.click(unpublishButtons[1]);

      await waitFor(() => {
        expect(mockedApiRequest).toHaveBeenCalledWith(
          '/ms/v1/contents/quizzes/admin/tch-1/visibility',
          expect.objectContaining({
            method: 'POST',
            body: JSON.stringify({ version: 3, published: false }),
          })
        );
      });
    });
  });
});
