import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react-native';
import HomeDashboardScreen from '../../app/(tabs)/index';

jest.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    isAuthenticated: true,
    isHydrating: false,
    userEmail: 'learner@example.com',
    login: jest.fn(),
    logout: jest.fn(),
  }),
}));

function renderWithQuery(ui: React.ReactElement) {
  const client = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={client}>{ui}</QueryClientProvider>
  );
}

describe('HomeDashboardScreen', () => {
  const originalFetch = global.fetch;

  afterEach(() => {
    global.fetch = originalFetch;
  });

  it('renders gamification data from GET /api/v1/interactions/game/me', async () => {
    global.fetch = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({
        totalXp: 350,
        level: 3,
        xpIntoLevel: 50,
        xpForNextLevel: 300,
        currentStreak: 6,
        longestStreak: 12,
        todayXp: 40,
        dailyGoalXp: 50,
        goalCompletedToday: false,
        badges: [{ code: 'FIRST_REVIEW', awardedAt: '2026-12-16T00:00:00Z' }],
      }),
    } as Response);

    renderWithQuery(<HomeDashboardScreen />);

    await waitFor(() => {
      expect(screen.getByText('learner')).toBeTruthy();
    });
    expect(screen.getByText('350 XP')).toBeTruthy();
    expect(screen.getByText('6 ngày')).toBeTruthy();
    expect(screen.getByText('FIRST_REVIEW')).toBeTruthy();
  }, 15000);

  it('renders friendly "Chưa sẵn sàng" state on 404 without crashing', async () => {
    global.fetch = jest.fn().mockResolvedValue({
      ok: false,
      status: 404,
      json: async () => ({ code: 'NOT_FOUND', message: 'Not found' }),
    } as Response);

    renderWithQuery(<HomeDashboardScreen />);

    await waitFor(() => {
      expect(screen.getByText('Chưa sẵn sàng')).toBeTruthy();
    });
    expect(screen.getByRole('button', { name: 'Thử lại' })).toBeTruthy();
  });
});
