import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act, cleanup } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import { DictationModePanel } from '@/features/listening/dictation/DictationModePanel';
import {
  getLesson,
  getProgress,
  getTranscript,
  listNotes,
  putProgress,
  startLessonPlayback,
} from '@/api/listening';
import { playbackRegistry } from '@/features/listening/playbackSession';
import { PlayerAdapter, PlayerErrorEvent, PlayerLifecycleState } from '@/features/listening/player/PlayerAdapter';
import { ApiError } from '@/types/api';
import { LessonDetail, LessonTranscript } from '@/types/listening';

let mockIsAuthenticated = true;
let mockUserId = 'user-learner-1';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: mockIsAuthenticated
      ? {
          userId: mockUserId,
          email: 'learner@toeic.vn',
          displayName: 'Learner One',
          role: 'LEARNER',
          roles: ['LEARNER'],
        }
      : null,
    roles: mockIsAuthenticated ? ['LEARNER'] : [],
    permissions: mockIsAuthenticated ? ['listening:private:write', 'interaction:write'] : [],
    isAuthenticated: mockIsAuthenticated,
    isLoading: false,
    hasRole: () => mockIsAuthenticated,
    hasPermission: () => mockIsAuthenticated,
    logout: vi.fn(),
    login: vi.fn(),
    refreshRbac: vi.fn(),
  }),
}));

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    getLesson: vi.fn(),
    getTranscript: vi.fn(),
    startLessonPlayback: vi.fn(),
    getProgress: vi.fn(),
    putProgress: vi.fn(),
    listNotes: vi.fn(),
  };
});

const sampleLesson: LessonDetail = {
  id: 'lesson-dict-1',
  scope: 'PRIVATE',
  status: 'PUBLISHED',
  title: 'Dictation Sample Lesson',
  description: 'Sample description',
  topic: 'BUSINESS',
  level: 'BEGINNER',
  version: 3,
  transcript: {} as never,
  linkedQuiz: null,
  isOwner: true,
  publishedAt: '2026-12-01T00:00:00Z',
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  source: {
    type: 'UPLOAD',
    media: {
      mediaId: 'media-1',
      sizeBytes: 1024,
      faststart: true,
    },
  },
};

const sampleTranscript: LessonTranscript = {
  version: 3,
  segments: [
    { startMs: 1000, endMs: 4000, text: 'Hello world' },
    { startMs: 5000, endMs: 8000, text: 'Good morning' },
  ],
};

function createFakeAdapter() {
  const errorListeners = new Set<(e: PlayerErrorEvent) => void>();
  const stateListeners = new Set<(s: PlayerLifecycleState) => void>();
  const adapter: PlayerAdapter = {
    sourceType: 'UPLOAD',
    currentTime: 0,
    duration: 30,
    availableRates: [1],
    play: vi.fn(() => {
      stateListeners.forEach((cb) => cb('playing'));
    }),
    pause: vi.fn(() => {
      stateListeners.forEach((cb) => cb('paused'));
    }),
    seek: vi.fn(),
    setRate: vi.fn(),
    getRate: () => 1,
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
  };

  return {
    adapter,
    emitError() {
      errorListeners.forEach((cb) =>
        cb({ source: 'UPLOAD', message: 'Media error', recoverable: true })
      );
    },
  };
}

function renderPlayer() {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/learner/listening/lesson-dict-1']}>
        <Routes>
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('Wave 10D-4b Dictation Integration (AT-X18, AT-X34, AT-X36)', () => {
  beforeEach(() => {
    mockIsAuthenticated = true;
    mockUserId = 'user-learner-1';
    vi.mocked(getLesson).mockResolvedValue(sampleLesson);
    vi.mocked(getTranscript).mockResolvedValue(sampleTranscript);
    vi.mocked(startLessonPlayback).mockResolvedValue({
      expiresAt: '2026-12-01T10:00:00Z',
      renewAfter: '2026-12-01T09:55:00Z',
    } as never);
    vi.mocked(getProgress).mockResolvedValue({
      lessonId: 'lesson-dict-1',
      lastPositionMs: 2000,
      maxPositionMs: 5000,
      playbackRate: 1,
      completed: false,
      updatedAt: '2026-12-01T00:00:00Z',
    });
    vi.mocked(putProgress).mockResolvedValue({
      lessonId: 'lesson-dict-1',
      lastPositionMs: 2000,
      maxPositionMs: 5000,
      playbackRate: 1,
      completed: false,
      updatedAt: '2026-12-01T00:00:00Z',
    });
    vi.mocked(listNotes).mockResolvedValue([]);
  });

  afterEach(async () => {
    cleanup();
    await playbackRegistry.stopAll();
    vi.restoreAllMocks();
  });

  it('AT-X18 & AT-X34: isolates from putProgress, does not use storage, and clears state on exit', async () => {
    const localSetSpy = vi.spyOn(Storage.prototype, 'setItem');
    const fetchSpy = vi.spyOn(globalThis, 'fetch');

    const { unmount } = renderPlayer();

    const enterBtn = await screen.findByRole('button', { name: 'Chép chính tả' });
    fireEvent.click(enterBtn);

    await screen.findByText('Chế độ Chép chính tả (Dictation)');
    const putCountOnEnter = vi.mocked(putProgress).mock.calls.length;

    const input = screen.getByLabelText(/Nội dung bạn nghe được/i);
    fireEvent.change(input, { target: { value: 'hello world' } });
    fireEvent.click(screen.getByRole('button', { name: 'Kiểm tra' }));

    expect(screen.getByText(/Độ chính xác: 100%/i)).toBeInTheDocument();

    // Simulate visibilitychange while in dictation
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'));
    });

    // No extra putProgress calls, no localStorage/sessionStorage writes, no fetch with dictation answers
    expect(vi.mocked(putProgress).mock.calls.length).toBe(putCountOnEnter);
    expect(localSetSpy).not.toHaveBeenCalled();
    expect(fetchSpy).not.toHaveBeenCalled();

    // Exit dictation and re-enter -> state must be cleared
    fireEvent.click(screen.getByRole('button', { name: 'Thoát Dictation' }));
    const reEnterBtn = await screen.findByRole('button', { name: 'Chép chính tả' });
    fireEvent.click(reEnterBtn);

    const freshInput = await screen.findByLabelText(/Nội dung bạn nghe được/i);
    expect((freshInput as HTMLTextAreaElement).value).toBe('');
    expect(screen.queryByText(/Độ chính xác:/i)).not.toBeInTheDocument();

    unmount();
    expect(vi.mocked(putProgress).mock.calls.length).toBe(putCountOnEnter + 1);
  });

  it('AT-X34: stops playbackRegistry and exits on logout', async () => {
    const stopAllSpy = vi.spyOn(playbackRegistry, 'stopAll').mockResolvedValue(undefined);
    const onExit = vi.fn();
    const fake = createFakeAdapter();

    const { rerender } = render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    mockIsAuthenticated = false;
    rerender(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    await waitFor(() => {
      expect(stopAllSpy).toHaveBeenCalled();
      expect(onExit).toHaveBeenCalled();
    });
  });

  it('AT-X36: invalidates session on adapter error when lessonVersion changes or playback is denied', async () => {
    const fake = createFakeAdapter();
    const onExit = vi.fn();

    render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    // Case 1: getLesson returns 200 with same version, but playback is denied (410)
    vi.mocked(getLesson).mockResolvedValueOnce(sampleLesson);
    vi.mocked(startLessonPlayback).mockRejectedValueOnce(
      new ApiError(410, 'Gone', 'MEDIA_UNAVAILABLE')
    );

    act(() => {
      fake.emitError();
    });

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(
      'Bài nghe đã được cập nhật/không còn khả dụng, hãy bắt đầu lại'
    );
  });

  it('AT-X36: preserves session and typed answers on transient 5xx/network errors', async () => {
    const fake = createFakeAdapter();
    const onExit = vi.fn();

    render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    const input = screen.getByLabelText(/Nội dung bạn nghe được/i);
    fireEvent.change(input, { target: { value: 'typed answer' } });

    vi.mocked(getLesson).mockRejectedValueOnce(new ApiError(503, 'Service Unavailable', 'DEPENDENCY_UNAVAILABLE'));

    act(() => {
      fake.emitError();
    });

    await waitFor(() => {
      expect(getLesson).toHaveBeenCalled();
    });

    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect((screen.getByLabelText(/Nội dung bạn nghe được/i) as HTMLTextAreaElement).value).toBe(
      'typed answer'
    );
  });

  it.each([404, 410, 401, 403])(
    'AT-X36 (d): invalidates session and clears input when getLesson rejects with %i',
    async (status) => {
      const fake = createFakeAdapter();
      const onExit = vi.fn();

      render(
        <DictationModePanel
          lessonId="lesson-dict-1"
          lessonVersion={3}
          mediaId="media-1"
          sourceType="UPLOAD"
          adapter={fake.adapter}
          durationSec={30}
          segments={sampleTranscript.segments}
          onExit={onExit}
        />
      );

      const input = screen.getByLabelText(/Nội dung bạn nghe được/i);
      fireEvent.change(input, { target: { value: 'typed answer' } });

      vi.mocked(getLesson).mockRejectedValueOnce(new ApiError(status, 'Error', 'ERROR'));

      act(() => {
        fake.emitError();
      });

      const alert = await screen.findByRole('alert');
      expect(alert).toHaveTextContent(
        'Bài nghe đã được cập nhật/không còn khả dụng, hãy bắt đầu lại'
      );
      expect(screen.queryByLabelText(/Nội dung bạn nghe được/i)).not.toBeInTheDocument();
      expect(screen.queryByText(/Tổng kết phiên/i)).not.toBeInTheDocument();
    }
  );

  it('AT-X36 (f): preserves session when startLessonPlayback rejects with 503', async () => {
    const fake = createFakeAdapter();
    const onExit = vi.fn();

    render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    const input = screen.getByLabelText(/Nội dung bạn nghe được/i);
    fireEvent.change(input, { target: { value: 'keep my answer' } });

    vi.mocked(getLesson).mockResolvedValueOnce(sampleLesson);
    vi.mocked(startLessonPlayback).mockRejectedValueOnce(
      new ApiError(503, 'Service Unavailable', 'DEPENDENCY_UNAVAILABLE')
    );

    act(() => {
      fake.emitError();
    });

    await waitFor(() => {
      expect(startLessonPlayback).toHaveBeenCalled();
    });

    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect((screen.getByLabelText(/Nội dung bạn nghe được/i) as HTMLTextAreaElement).value).toBe(
      'keep my answer'
    );
  });

  it.each([404, 403])(
    'AT-X36 (f): invalidates session when startLessonPlayback rejects with %i',
    async (status) => {
      const fake = createFakeAdapter();
      const onExit = vi.fn();

      render(
        <DictationModePanel
          lessonId="lesson-dict-1"
          lessonVersion={3}
          mediaId="media-1"
          sourceType="UPLOAD"
          adapter={fake.adapter}
          durationSec={30}
          segments={sampleTranscript.segments}
          onExit={onExit}
        />
      );

      vi.mocked(getLesson).mockResolvedValueOnce(sampleLesson);
      vi.mocked(startLessonPlayback).mockRejectedValueOnce(new ApiError(status, 'Denied', 'ERROR'));

      act(() => {
        fake.emitError();
      });

      const alert = await screen.findByRole('alert');
      expect(alert).toHaveTextContent(
        'Bài nghe đã được cập nhật/không còn khả dụng, hãy bắt đầu lại'
      );
    }
  );

  it('AT-X36 (e): invalidates session when lessonVersion changes', async () => {
    const fake = createFakeAdapter();
    const onExit = vi.fn();

    render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    vi.mocked(getLesson).mockResolvedValueOnce({ ...sampleLesson, version: 4 });

    act(() => {
      fake.emitError();
    });

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(
      'Bài nghe đã được cập nhật/không còn khả dụng, hãy bắt đầu lại'
    );
  });

  it('AT-X35 (a): pauses pending play and does not increment replay count when switching segment before playing event', async () => {
    const fake = createFakeAdapter();
    vi.mocked(fake.adapter.play).mockImplementation(() => {
      // Pending play: 'playing' event has not fired yet
    });
    const onExit = vi.fn();

    render(
      <DictationModePanel
        lessonId="lesson-dict-1"
        lessonVersion={3}
        mediaId="media-1"
        sourceType="UPLOAD"
        adapter={fake.adapter}
        durationSec={30}
        segments={sampleTranscript.segments}
        onExit={onExit}
      />
    );

    fireEvent.click(screen.getByRole('button', { name: 'Phát đoạn' }));
    expect(fake.adapter.play).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: 'Đoạn tiếp theo' }));
    expect(fake.adapter.pause).toHaveBeenCalledTimes(1);
    expect(screen.getByText(/Nghe lại còn: 3 \/ 3/i)).toBeInTheDocument();
  });
});
