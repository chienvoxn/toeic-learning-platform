import React from 'react';
import fs from 'node:fs';
import path from 'node:path';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import HomeDashboardScreen from '../../app/(tabs)/index';

const mockPush = jest.fn();

jest.mock('expo-router', () => ({
  useRouter: () => ({ push: mockPush }),
}));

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
    mockPush.mockClear();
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
        badges: [{ code: 'L?n �n �?u ti�n', awardedAt: '2026-12-16T00:00:00Z' }],
      }),
    } as Response);

    renderWithQuery(<HomeDashboardScreen />);

    await waitFor(() => {
      expect(screen.getByText('learner')).toBeTruthy();
    });
    expect(screen.getByText('350 XP')).toBeTruthy();
    expect(screen.getByText('6 ngày')).toBeTruthy();
    expect(screen.getByText('L?n �n �?u ti�n')).toBeTruthy();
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

  it('renders action cards that navigate to vocabulary and listening tabs without placeholder text', async () => {
    global.fetch = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({
        totalXp: 100,
        level: 2,
        xpIntoLevel: 20,
        xpForNextLevel: 100,
        currentStreak: 1,
        longestStreak: 2,
        todayXp: 10,
        dailyGoalXp: 50,
        goalCompletedToday: false,
        badges: [],
      }),
    } as Response);

    renderWithQuery(<HomeDashboardScreen />);

    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Ôn tập từ vựng' })).toBeTruthy();
    });
    expect(screen.queryByText('Sắp có (G4)')).toBeNull();
    expect(screen.queryByText('Sắp có (G5)')).toBeNull();

    fireEvent.press(screen.getByRole('button', { name: 'Ôn tập từ vựng' }));
    expect(mockPush).toHaveBeenCalledWith('/(tabs)/vocabulary');

    fireEvent.press(screen.getByRole('button', { name: 'Luyện nghe' }));
    expect(mockPush).toHaveBeenCalledWith('/(tabs)/listening');
  });

  it('configures friendly Vietnamese stack titles without raw [param] brackets', () => {
    const layoutSource = fs.readFileSync(
      path.resolve(__dirname, '../../app/_layout.tsx'),
      'utf8'
    );
    const titleMatches = [...layoutSource.matchAll(/<Stack\.Screen[^>]*options=\{\{[^}]*title:\s*'([^']+)'/g)].map(
      (m) => m[1]
    );
    expect(titleMatches.length).toBeGreaterThanOrEqual(5);
    for (const title of titleMatches) {
      expect(title).not.toContain('[');
    }
    expect(layoutSource).toContain('name="study/[deckId]" options={{ title: \'Học từ\' }}');
    expect(layoutSource).toContain('name="vocabulary/[deckId]" options={{ title: \'Bộ từ\' }}');
    expect(layoutSource).toContain('name="listening/[lessonId]" options={{ title: \'Luyện nghe\' }}');
  });
});
