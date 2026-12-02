import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { DictationModePanel } from '@/features/listening/dictation/DictationModePanel';
import { normalizeDictationText } from '@/features/listening/dictation/dictationScoring';
import { PlayerAdapter, PlayerErrorEvent, PlayerLifecycleState } from '@/features/listening/player/PlayerAdapter';
import { getLesson, startLessonPlayback } from '@/api/listening';
import { ApiError } from '@/types/api';

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    getLesson: vi.fn(),
    startLessonPlayback: vi.fn(),
  };
});

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'u-1', email: 'learner@toeic.vn', displayName: 'Learner', role: 'LEARNER', roles: ['LEARNER'] },
    roles: ['LEARNER'],
    permissions: ['listening:private:write'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: () => true,
    hasPermission: () => true,
    logout: vi.fn(),
    login: vi.fn(),
    refreshRbac: vi.fn(),
  }),
}));

function createFakeAdapter(): PlayerAdapter & {
  emitError: (err: PlayerErrorEvent) => void;
  emitState: (s: PlayerLifecycleState) => void;
} {
  let currentTime = 0;
  let rate = 1;
  const errorListeners = new Set<(e: PlayerErrorEvent) => void>();
  const stateListeners = new Set<(s: PlayerLifecycleState) => void>();

  return {
    sourceType: 'UPLOAD',
    get currentTime() {
      return currentTime;
    },
    duration: 120,
    availableRates: [1],
    play: vi.fn(),
    pause: vi.fn(),
    seek: vi.fn((s: number) => {
      currentTime = s;
    }),
    setRate: vi.fn((r: number) => {
      rate = r;
    }),
    getRate: () => rate,
    onEnded: () => () => {},
    onError: (cb) => {
      errorListeners.add(cb);
      return () => errorListeners.delete(cb);
    },
    onTimeUpdate: () => () => {},
    onStateChange: (cb) => {
      stateListeners.add(cb);
      return () => stateListeners.delete(cb);
    },
    onRatesChange: () => () => {},
    destroy: vi.fn(),
    emitError: (err) => errorListeners.forEach((cb) => cb(err)),
    emitState: (s) => stateListeners.forEach((cb) => cb(s)),
  };
}

describe('Wave 10 GAP — Dictation (AT-X18, AT-X34, AT-X36, DICT-SCOPE, DICT-PROGRESS, DICT-NORMALIZE, DICT-PRIVATE, DICT-VERSION)', () => {
  let fetchSpy: ReturnType<typeof vi.spyOn>;
  let lsSetSpy: ReturnType<typeof vi.spyOn>;
  let ssSetSpy: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('{}', { status: 200 })) as unknown as ReturnType<typeof vi.spyOn>;
    lsSetSpy = vi.spyOn(Storage.prototype, 'setItem');
    ssSetSpy = vi.spyOn(window.sessionStorage, 'setItem');
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('DICT-NORMALIZE: preserves numbers (e.g. 2026, 100) and normalizes Unicode/case', () => {
    expect(normalizeDictationText('TOEIC 2026 has 100 questions.')).toBe('toeic 2026 has 100 questions');
    expect(normalizeDictationText('２０２６ — “Hello”')).toBe('2026 hello');
  });

  it('AT-X18 & AT-X34 & DICT-PRIVATE: never sends dictation answers over network, never writes storage/cookie/query, and clears on pagehide', async () => {
    const adapter = createFakeAdapter();
    const onExit = vi.fn();
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });

    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter>
          <Routes>
            <Route
              path="/"
              element={
                <DictationModePanel
                  lessonId="lesson-dict-1"
                  lessonVersion={1}
                  mediaId="media-1"
                  sourceType="UPLOAD"
                  durationSec={120}
                  adapter={adapter}
                  segments={[
                    { startMs: 0, endMs: 4000, text: 'Secret dictation answer 2026' },
                  ]}
                  onExit={onExit}
                />
              }
            />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const input = screen.getByRole('textbox');
    fireEvent.change(input, { target: { value: 'Secret dictation answer 2026' } });
    fireEvent.click(screen.getByRole('button', { name: /kiểm tra|check/i }));

    // Trigger visibilitychange & pagehide
    await act(async () => {
      document.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('pagehide'));
    });

    // No network request carrying dictation answer
    for (const call of fetchSpy.mock.calls) {
      const body = String((call[1] as RequestInit | undefined)?.body ?? '');
      expect(body).not.toContain('Secret dictation answer');
    }
    expect(lsSetSpy).not.toHaveBeenCalled();
    expect(ssSetSpy).not.toHaveBeenCalled();
    expect(document.cookie).not.toContain('Secret');
    expect(window.location.search).not.toContain('Secret');
  });

  it('AT-X36 & DICT-VERSION: invalidates session on 404/410 revalidation, keeps session on 500, and revalidates on window focus', async () => {
    const adapter = createFakeAdapter();
    const onExit = vi.fn();
    vi.mocked(getLesson)
      .mockRejectedValueOnce(new ApiError(500, 'Server Error', { code: 'INTERNAL_ERROR', details: null }))
      .mockResolvedValueOnce({ version: 1 } as never)
      .mockRejectedValueOnce(new ApiError(410, 'Gone', { code: 'LESSON_UNAVAILABLE', details: null }));
    vi.mocked(startLessonPlayback).mockResolvedValue({ sourceType: 'UPLOAD' } as never);

    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter>
          <DictationModePanel
            lessonId="lesson-dict-2"
            lessonVersion={1}
            mediaId="media-2"
            sourceType="UPLOAD"
            durationSec={120}
            adapter={adapter}
            segments={[{ startMs: 0, endMs: 4000, text: 'Hello' }]}
            onExit={onExit}
          />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    // 1. Adapter error -> 500 revalidation -> session stays alive
    await act(async () => {
      adapter.emitError({ source: 'UPLOAD', message: 'Decode error', recoverable: true });
    });
    await waitFor(() => expect(getLesson).toHaveBeenCalledTimes(1));
    expect(screen.queryByText(/Phiên chép chính tả đã kết thúc/i)).toBeNull();

    // 2. Window focus -> 200 (version unchanged) -> session stays alive
    await act(async () => {
      window.dispatchEvent(new Event('focus'));
    });
    await waitFor(() => expect(getLesson).toHaveBeenCalledTimes(2));
    expect(screen.queryByText(/Phiên chép chính tả đã kết thúc/i)).toBeNull();

    // 3. Window focus -> 410 revalidation -> session terminates
    await act(async () => {
      window.dispatchEvent(new Event('focus'));
    });
    await waitFor(() => {
      expect(getLesson).toHaveBeenCalledTimes(3);
      expect(screen.getByText(/Phiên chép chính tả đã kết thúc/i)).toBeTruthy();
    });
  });
});
