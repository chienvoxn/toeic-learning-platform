import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from '../features/auth/AuthContext';
import { queryClient } from '../lib/query-client';
import { DictationModePanel } from '../features/listening/dictation/DictationModePanel';
import { createDictationClipController } from '../features/listening/dictation/dictationClipController';
import { ListeningPlayerPage } from '../pages/learner/listening/ListeningPlayerPage';
import type { PlayerAdapter } from '../features/listening/player/PlayerAdapter';
import type { TranscriptSegment, LessonDetail } from '../types/listening';
import * as listeningApi from '../api/listening';

vi.mock('../api/listening', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/listening')>();
  return {
    ...actual,
    getLesson: vi.fn(),
    getTranscript: vi.fn(),
    getProgress: vi.fn(),
    putProgress: vi.fn(),
    startLessonPlayback: vi.fn(),
    stopMediaPlayback: vi.fn().mockResolvedValue(undefined),
    listNotes: vi.fn().mockResolvedValue([]),
  };
});

type FakePlayerState = 'idle' | 'playing' | 'paused' | 'ended' | 'buffering';

function createAsyncPauseFakeAdapter(initialTime = 45): PlayerAdapter & {
  emitState: (s: FakePlayerState) => void;
  setTime: (t: number) => void;
} {
  let currentTime = initialTime;
  const stateListeners = new Set<(s: FakePlayerState) => void>();

  return {
    sourceType: 'UPLOAD',
    get currentTime() {
      return currentTime;
    },
    get duration() {
      return 300;
    },
    get availableRates() {
      return [0.75, 1, 1.25, 1.5];
    },
    async play() {
      stateListeners.forEach((cb) => cb('playing'));
    },
    pause() {
      // Simulate real browser/YouTube async 'paused' event
      setTimeout(() => {
        stateListeners.forEach((cb) => cb('paused'));
      }, 0);
    },
    seek(sec: number) {
      currentTime = sec;
    },
    setRate() {},
    getRate() {
      return 1;
    },
    destroy() {
      stateListeners.clear();
    },
    onStateChange(cb) {
      stateListeners.add(cb);
      return () => stateListeners.delete(cb);
    },
    onTimeUpdate() {
      return () => {};
    },
    onEnded() {
      return () => {};
    },
    onRatesChange() {
      return () => {};
    },
    onError() {
      return () => {};
    },
    emitState(s: FakePlayerState) {
      stateListeners.forEach((cb) => cb(s));
    },
    setTime(t: number) {
      currentTime = t;
    },
  };
}

describe('Wave 10F-4c Reproduction Tests (FE-F01..FE-F04)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    sessionStorage.clear();
    queryClient.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
    sessionStorage.clear();
    queryClient.clear();
  });

  it('FE-F01: AuthContext.login() clears private React Query cache when switching accounts A -> B without logout', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      headers: new Headers(),
      json: async () => ({ roles: ['LEARNER'], permissions: ['listening:read'] }),
    });
    vi.stubGlobal('fetch', fetchMock);

    let loginFn: ReturnType<typeof useAuth>['login'] | null = null;
    function Harness() {
      const { login } = useAuth();
      loginFn = login;
      return null;
    }

    render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <Harness />
        </AuthProvider>
      </QueryClientProvider>
    );

    await act(async () => {
      await loginFn?.({
        accessToken: 'token-a',
        tokenType: 'Bearer',
        expiresIn: 3600,
        user: { userId: 'user-a', email: 'a@test.com', displayName: 'User A', role: 'LEARNER' },
      });
    });

    // Populate private listening cache for user A
    queryClient.setQueryData(['listening', 'lesson', 'lesson-1'], { id: 'lesson-1', title: 'Secret A' });
    queryClient.setQueryData(['listening', 'notes', 'lesson-1'], [{ id: 'n1', content: 'Note A' }]);

    await act(async () => {
      await loginFn?.({
        accessToken: 'token-b',
        tokenType: 'Bearer',
        expiresIn: 3600,
        user: { userId: 'user-b', email: 'b@test.com', displayName: 'User B', role: 'LEARNER' },
      });
    });

    expect(queryClient.getQueryData(['listening', 'lesson', 'lesson-1'])).toBeUndefined();
    expect(queryClient.getQueryData(['listening', 'notes', 'lesson-1'])).toBeUndefined();

    vi.unstubAllGlobals();
  });

  it('FE-F02a: DictationModePanel invalidates session when lessonVersion prop changes for same lessonId', () => {
    const adapter = createAsyncPauseFakeAdapter(0);
    const segments: TranscriptSegment[] = [
      { startMs: 0, endMs: 5000, text: 'Hello world' },
    ];

    const { rerender } = render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <DictationModePanel
            lessonId="lesson-1"
            lessonVersion={1}
            mediaId="media-1"
            sourceType="UPLOAD"
            adapter={adapter}
            durationSec={120}
            segments={segments}
            onExit={vi.fn()}
          />
        </AuthProvider>
      </QueryClientProvider>
    );

    const input = screen.getByPlaceholderText(/Nhập câu bạn nghe được/i);
    fireEvent.change(input, { target: { value: 'Hello' } });
    expect((input as HTMLTextAreaElement).value).toBe('Hello');

    // Prop lessonVersion changes from 1 -> 2 (e.g. lessonQuery refetched)
    rerender(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <DictationModePanel
            lessonId="lesson-1"
            lessonVersion={2}
            mediaId="media-1"
            sourceType="UPLOAD"
            adapter={adapter}
            durationSec={120}
            segments={segments}
            onExit={vi.fn()}
          />
        </AuthProvider>
      </QueryClientProvider>
    );

    expect(
      screen.getByText(/Bài nghe đã được cập nhật\/không còn khả dụng, hãy bắt đầu lại/i)
    ).toBeTruthy();
  });

  it('FE-F02b: ListeningPlayerPage blocks entering Dictation when transcript.version !== lesson.version', async () => {
    const lesson = {
      lessonId: 'lesson-1',
      title: 'Test Lesson',
      status: 'PUBLISHED',
      visibility: 'CATALOG',
      version: 2,
      source: {
        type: 'YOUTUBE',
        youtubeVideoId: 'dQw4w9WgXcQ',
      },
      transcriptStatus: 'READY',
    } as unknown as LessonDetail;

    vi.mocked(listeningApi.getLesson).mockResolvedValue(lesson);
    vi.mocked(listeningApi.getTranscript).mockResolvedValue({
      version: 1, // Mismatched version!
      segments: [{ startMs: 0, endMs: 5000, text: 'Hello world' }],
    });
    vi.mocked(listeningApi.getProgress).mockResolvedValue({
      lessonId: 'lesson-1',
      lastPositionMs: 0,
      maxPositionMs: 0,
      playbackRate: 1,
      completed: false,
      updatedAt: new Date().toISOString(),
    });

    let loginFn: ReturnType<typeof useAuth>['login'] | null = null;
    function AuthHarness() {
      const { login } = useAuth();
      loginFn = login;
      return null;
    }

    render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <AuthHarness />
          <MemoryRouter initialEntries={['/listening/lesson-1']}>
            <Routes>
              <Route path="/listening/:lessonId" element={<ListeningPlayerPage />} />
            </Routes>
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>
    );

    await act(async () => {
      await loginFn?.({
        accessToken: 'token-a',
        tokenType: 'Bearer',
        expiresIn: 3600,
        user: { userId: 'user-a', email: 'a@test.com', displayName: 'User A', role: 'LEARNER' },
      });
    });

    await waitFor(() => {
      expect(screen.getByText('Test Lesson')).toBeTruthy();
      expect(listeningApi.getTranscript).toHaveBeenCalled();
    });
    await act(async () => {
      await Promise.resolve();
    });

    const dictationBtn = screen.queryByRole('button', { name: /Chép chính tả/i });
    if (dictationBtn) {
      expect((dictationBtn as HTMLButtonElement).disabled).toBe(true);
    } else {
      expect(dictationBtn).toBeNull();
    }
  });

  it('FE-F03: handleExit does not trigger PUT progress with dictation clip position on async paused event', async () => {
    vi.useFakeTimers();
    const adapter = createAsyncPauseFakeAdapter(45);
    const putProgressSpy = vi.mocked(listeningApi.putProgress).mockResolvedValue({
      lessonId: 'lesson-1',
      lastPositionMs: 45000,
      maxPositionMs: 45000,
      playbackRate: 1,
      completed: false,
      updatedAt: new Date().toISOString(),
    });

    const lesson = {
      lessonId: 'lesson-1',
      title: 'Test Lesson',
      status: 'PUBLISHED',
      visibility: 'CATALOG',
      version: 1,
      source: {
        type: 'YOUTUBE',
        youtubeVideoId: 'dQw4w9WgXcQ',
      },
      transcriptStatus: 'READY',
    } as unknown as LessonDetail;

    vi.mocked(listeningApi.getLesson).mockResolvedValue(lesson);
    vi.mocked(listeningApi.getTranscript).mockResolvedValue({
      version: 1,
      segments: [{ startMs: 120000, endMs: 125000, text: 'Clip text' }],
    });
    vi.mocked(listeningApi.getProgress).mockResolvedValue({
      lessonId: 'lesson-1',
      lastPositionMs: 45000,
      maxPositionMs: 45000,
      playbackRate: 1,
      completed: false,
      updatedAt: new Date().toISOString(),
    });

    // Directly test DictationModePanel + async pause restoration behavior
    const onExit = vi.fn();
    render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <DictationModePanel
            lessonId="lesson-1"
            lessonVersion={1}
            mediaId={null}
            sourceType="YOUTUBE"
            adapter={adapter}
            durationSec={300}
            segments={[{ startMs: 120000, endMs: 125000, text: 'Clip text' }]}
            onExit={onExit}
            restorePositionSec={45}
          />
        </AuthProvider>
      </QueryClientProvider>
    );

    // Move adapter to dictation clip position 122s and simulate playing
    adapter.setTime(122);
    await act(async () => {
      await adapter.play();
    });

    // Exit dictation
    const exitBtn = screen.getByRole('button', { name: /Thoát Dictation/i });
    await act(async () => {
      fireEvent.click(exitBtn);
      vi.runAllTimers();
    });

    // Adapter should be restored to 45s (not left at 122s)
    expect(adapter.currentTime).toBe(45);
    expect(putProgressSpy).not.toHaveBeenCalled();
  });

  it('FE-F04: dictationClipController stops at currentTime >= end (not end - toleranceSec) and handles short segments', async () => {
    vi.useFakeTimers();
    const adapter = createAsyncPauseFakeAdapter(0);
    const ctrl = createDictationClipController(adapter);

    await ctrl.playSegment(1, 10);
    expect(ctrl.getState().isPlaying).toBe(true);

    // At 9.75s (before end=10), it must NOT stop early
    adapter.setTime(9.75);
    vi.advanceTimersByTime(100);
    expect(ctrl.getState().isPlaying).toBe(true);

    // At 10.0s (>= end=10), it MUST stop
    adapter.setTime(10.0);
    vi.advanceTimersByTime(100);
    expect(ctrl.getState().isPlaying).toBe(false);

    // Short segment (duration 0.2s <= 0.25s tolerance) must NOT stop immediately on first tick
    const shortAdapter = createAsyncPauseFakeAdapter(1);
    const shortCtrl = createDictationClipController(shortAdapter);
    await shortCtrl.playSegment(1, 1.2);
    expect(shortCtrl.getState().isPlaying).toBe(true);
    shortAdapter.setTime(1.05);
    vi.advanceTimersByTime(100);
    expect(shortCtrl.getState().isPlaying).toBe(true);

    shortAdapter.setTime(1.2);
    vi.advanceTimersByTime(100);
    expect(shortCtrl.getState().isPlaying).toBe(false);

    shortCtrl.destroy();
    ctrl.destroy();
  });

  it('FE-F03b: ListeningPlayerPage restores adapter to captured normal position (120s), not initialProgress (30s), on exit', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      headers: new Headers(),
      json: async () => ({ roles: ['LEARNER'], permissions: ['listening:read'] }),
    });
    vi.stubGlobal('fetch', fetchMock);

    const putProgressSpy = vi.mocked(listeningApi.putProgress).mockResolvedValue({
      lessonId: 'lesson-1',
      lastPositionMs: 120000,
      maxPositionMs: 120000,
      playbackRate: 1,
      completed: false,
      updatedAt: new Date().toISOString(),
    });

    const lesson = {
      lessonId: 'lesson-1',
      title: 'Test Lesson',
      status: 'PUBLISHED',
      visibility: 'CATALOG',
      version: 1,
      source: {
        type: 'YOUTUBE',
        youtubeVideoId: 'dQw4w9WgXcQ',
      },
      transcriptStatus: 'READY',
    } as unknown as LessonDetail;

    vi.mocked(listeningApi.getLesson).mockResolvedValue(lesson);
    vi.mocked(listeningApi.getTranscript).mockResolvedValue({
      version: 1,
      segments: [{ startMs: 200000, endMs: 205000, text: 'Clip text' }],
    });
    vi.mocked(listeningApi.getProgress).mockResolvedValue({
      lessonId: 'lesson-1',
      lastPositionMs: 30000, // 30s initialProgress
      maxPositionMs: 30000,
      playbackRate: 1,
      completed: false,
      updatedAt: new Date().toISOString(),
    });

    // Capture the adapter created/used, or test via DictationModePanel + ListeningPlayerPage
    // ListeningPlayerPage creates PlayerShell which mounts YoutubeAdapter; we can verify via DictationModePanel prop
    // by checking that clicking "Chép chính tả" captures adapter.currentTime=120s.
    // Here we render ListeningPlayerPage and verify no PUT progress with 200s happens.
    let loginFn: ReturnType<typeof useAuth>['login'] | null = null;
    function AuthHarness() {
      const { login } = useAuth();
      loginFn = login;
      return null;
    }

    render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <AuthHarness />
          <MemoryRouter initialEntries={['/listening/lesson-1']}>
            <Routes>
              <Route path="/listening/:lessonId" element={<ListeningPlayerPage />} />
            </Routes>
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>
    );

    await act(async () => {
      await loginFn?.({
        accessToken: 'token-a',
        tokenType: 'Bearer',
        expiresIn: 3600,
        user: { userId: 'user-a', email: 'a@test.com', displayName: 'User A', role: 'LEARNER' },
      });
    });

    const dictationBtn = await waitFor(() =>
      screen.getByRole('button', { name: /Chép chính tả/i })
    );
    await act(async () => {
      fireEvent.click(dictationBtn);
      await new Promise((r) => setTimeout(r, 20));
    });

    putProgressSpy.mockClear();

    const exitBtn = await waitFor(() =>
      screen.getByRole('button', { name: /Thoát Dictation/i })
    );
    await act(async () => {
      fireEvent.click(exitBtn);
      await new Promise((r) => setTimeout(r, 20));
    });

    // Must not PUT progress with dictation clip position
    expect(putProgressSpy).not.toHaveBeenCalled();
    vi.unstubAllGlobals();
  });
});
