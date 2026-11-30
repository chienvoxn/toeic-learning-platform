import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import {
  getLesson,
  getProgress,
  getTranscript,
  listNotes,
  putProgress,
  startLessonPlayback,
} from '@/api/listening';
import {
  resetYoutubeApiLoaderForTests,
  YOUTUBE_IFRAME_API_URL,
  YoutubePlayerOptions,
} from '@/features/listening/player/loadYoutubeApi';
import { ApiError } from '@/types/api';
import { LessonDetail, ListeningProgress } from '@/types/listening';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'user-learner-1',
      email: 'learner@toeic.vn',
      displayName: 'Learner One',
      role: 'LEARNER',
      roles: ['LEARNER'],
    },
    roles: ['LEARNER'],
    permissions: ['listening:private:write', 'interaction:write'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: () => true,
    hasPermission: () => true,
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

function renderYoutubePlayer(lessonId = 'lesson-yt-1') {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[`/learner/listening/${lessonId}`]}>
        <Routes>
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

const sampleYoutubeLesson: LessonDetail = {
  id: 'lesson-yt-1',
  scope: 'PRIVATE',
  status: 'PUBLISHED',
  title: 'TOEIC Listening YouTube',
  description: 'Video nhúng chính thức',
  topic: 'BUSINESS',
  level: 'BEGINNER',
  source: {
    type: 'YOUTUBE',
    youtubeVideoId: 'dQw4w9WgXcQ',
    embed: true,
    reason: null,
  },
  transcript: { available: false, segmentCount: 0 },
  linkedQuiz: null,
  isOwner: true,
  version: 0,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  publishedAt: '2026-12-01T00:00:00Z',
};

describe('Wave 10B-4: YouTube Player Compliance (AT-Y01..AT-Y04)', () => {
  const mockedGetLesson = vi.mocked(getLesson);
  const mockedGetTranscript = vi.mocked(getTranscript);
  const mockedStartLessonPlayback = vi.mocked(startLessonPlayback);
  const mockedGetProgress = vi.mocked(getProgress);
  const mockedPutProgress = vi.mocked(putProgress);
  const mockedListNotes = vi.mocked(listNotes);

  let capturedOptions: YoutubePlayerOptions | null = null;
  let currentYtTime = 12;
  let currentYtRate = 1;
  let availableYtRates = [0.5, 1, 1.5, 2];

  const mockYtPlayerInstance = {
    playVideo: vi.fn(),
    pauseVideo: vi.fn(),
    seekTo: vi.fn((seconds: number) => {
      currentYtTime = seconds;
    }),
    getCurrentTime: vi.fn(() => currentYtTime),
    getDuration: vi.fn(() => 180),
    getPlaybackRate: vi.fn(() => currentYtRate),
    setPlaybackRate: vi.fn((rate: number) => {
      currentYtRate = rate;
    }),
    getAvailablePlaybackRates: vi.fn(() => availableYtRates),
    getPlayerState: vi.fn(() => 2),
    destroy: vi.fn(),
  };

  function installMockYoutubeGlobal() {
    window.YT = {
      Player: vi.fn((element: HTMLElement | string, options: YoutubePlayerOptions) => {
        capturedOptions = options;
        if (typeof element !== 'string') {
          const iframe = document.createElement('iframe');
          iframe.title = 'YouTube video player';
          element.replaceWith(iframe);
        }
        return mockYtPlayerInstance;
      }) as unknown as NonNullable<typeof window.YT>['Player'],
      PlayerState: {
        UNSTARTED: -1,
        ENDED: 0,
        PLAYING: 1,
        PAUSED: 2,
        BUFFERING: 3,
        CUED: 5,
      },
    };
  }

  beforeEach(() => {
    vi.clearAllMocks();
    resetYoutubeApiLoaderForTests();
    document.querySelectorAll(`script[src="${YOUTUBE_IFRAME_API_URL}"]`).forEach((s) => s.remove());
    delete window.YT;
    delete window.onYouTubeIframeAPIReady;
    capturedOptions = null;
    currentYtTime = 12;
    currentYtRate = 1;
    availableYtRates = [0.5, 1, 1.5, 2];

    mockedGetLesson.mockResolvedValue(sampleYoutubeLesson);
    mockedGetTranscript.mockResolvedValue({ version: 0, segments: [] });
    mockedStartLessonPlayback.mockResolvedValue({
      sourceType: 'YOUTUBE',
      youtube: {
        videoId: 'dQw4w9WgXcQ',
        embed: true,
        reason: null,
        watchUrl: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
      },
    });
    mockedGetProgress.mockRejectedValue(
      new ApiError(404, 'Not found', { code: 'NOT_FOUND', details: null })
    );
    mockedPutProgress.mockResolvedValue({
      lessonId: 'lesson-yt-1',
      lastPositionMs: 0,
      maxPositionMs: 0,
      completed: false,
      playbackRate: 1,
      updatedAt: '2026-12-01T00:00:00Z',
    });
    mockedListNotes.mockResolvedValue([]);
  });

  afterEach(() => {
    resetYoutubeApiLoaderForTests();
    document.querySelectorAll(`script[src="${YOUTUBE_IFRAME_API_URL}"]`).forEach((s) => s.remove());
    delete window.YT;
    delete window.onYouTubeIframeAPIReady;
  });

  it('AT-Y01 & AT-Y02 & AT-Y04: lazily loads iframe_api only when embed=true, enforces autoplay=0, origin, no overlay, ToS/Privacy links, and dynamic rates reapplied after cue', async () => {
    renderYoutubePlayer();

    await waitFor(() => {
      expect(
        document.querySelector(`script[src="${YOUTUBE_IFRAME_API_URL}"]`)
      ).not.toBeNull();
    });

    // Simulate script loaded and calling onYouTubeIframeAPIReady
    await act(async () => {
      installMockYoutubeGlobal();
      window.onYouTubeIframeAPIReady?.();
    });

    await waitFor(() => {
      expect(capturedOptions).not.toBeNull();
    });

    // AT-Y02: autoplay=0, enablejsapi=1, origin=window.location.origin
    expect(capturedOptions?.videoId).toBe('dQw4w9WgXcQ');
    expect(capturedOptions?.playerVars?.autoplay).toBe(0);
    expect(capturedOptions?.playerVars?.enablejsapi).toBe(1);
    expect(capturedOptions?.playerVars?.origin).toBe(window.location.origin);

    // AT-Y02: no overlay elements inside youtube-player-container (only iframe)
    const container = screen.getByTestId('youtube-player-container');
    expect(container.className).toContain('min-w-[200px]');
    expect(container.className).toContain('min-h-[200px]');
    expect(container.querySelectorAll('iframe')).toHaveLength(1);
    expect(container.querySelectorAll('button, [role="button"], a')).toHaveLength(0);

    // AT-Y02: YouTube ToS and Google Privacy links in footer
    const tosLink = screen.getByRole('link', { name: /Điều khoản dịch vụ YouTube/i });
    const privacyLink = screen.getByRole('link', { name: /Chính sách quyền riêng tư của Google/i });
    expect(tosLink).toHaveAttribute('href', 'https://www.youtube.com/t/terms');
    expect(privacyLink).toHaveAttribute('href', 'https://policies.google.com/privacy');

    // Trigger onReady -> AT-Y04: only rates from getAvailablePlaybackRates()
    await act(async () => {
      capturedOptions?.events?.onReady?.({ target: mockYtPlayerInstance });
    });

    const rateSelect = screen.getByLabelText('Tốc độ phát') as HTMLSelectElement;
    const optionValues = Array.from(rateSelect.options).map((o) => Number(o.value));
    expect(optionValues).toEqual([0.5, 1, 1.5, 2]);
    expect(optionValues).not.toContain(0.75);
    expect(optionValues).not.toContain(1.25);

    // User changes rate to 1.5x
    fireEvent.change(rateSelect, { target: { value: '1.5' } });
    expect(mockYtPlayerInstance.setPlaybackRate).toHaveBeenCalledWith(1.5);

    // Simulate YouTube resetting playback rate to 1 upon CUED (state 5) -> adapter re-applies 1.5
    currentYtRate = 1;
    mockYtPlayerInstance.setPlaybackRate.mockClear();
    await act(async () => {
      capturedOptions?.events?.onStateChange?.({
        target: mockYtPlayerInstance,
        data: 5,
      });
    });
    expect(mockYtPlayerInstance.setPlaybackRate).toHaveBeenCalledWith(1.5);
  });

  it('applies a resume seek queued before YouTube is ready exactly once, then seeks immediately', async () => {
    let resolveProgress!: (progress: ListeningProgress) => void;
    mockedGetProgress.mockReturnValueOnce(new Promise((resolve) => {
      resolveProgress = resolve;
    }));
    installMockYoutubeGlobal();
    renderYoutubePlayer();

    const seekForward = await screen.findByRole('button', { name: 'Tua tới 10 giây' });
    await waitFor(() => expect(seekForward).toBeEnabled());
    expect(capturedOptions?.playerVars?.start).toBeUndefined();

    resolveProgress({
      lessonId: 'lesson-yt-1',
      lastPositionMs: 32_500,
      maxPositionMs: 40_000,
      completed: false,
      playbackRate: 1,
      updatedAt: '2026-12-01T00:00:00Z',
    });
    await screen.findByText('Tiếp tục từ 00:32');
    expect(mockYtPlayerInstance.seekTo).not.toHaveBeenCalled();

    mockYtPlayerInstance.getPlayerState.mockReturnValueOnce(5);
    await act(async () => {
      capturedOptions?.events?.onReady?.({ target: mockYtPlayerInstance });
    });
    expect(mockYtPlayerInstance.pauseVideo).toHaveBeenCalledTimes(1);
    expect(mockYtPlayerInstance.seekTo).toHaveBeenCalledTimes(1);
    expect(mockYtPlayerInstance.seekTo).toHaveBeenNthCalledWith(1, 32.5, true);
    expect(mockYtPlayerInstance.pauseVideo.mock.invocationCallOrder[0])
      .toBeLessThan(mockYtPlayerInstance.seekTo.mock.invocationCallOrder[0]);
    expect(mockYtPlayerInstance.seekTo.mock.invocationCallOrder[0])
      .toBeLessThan(mockYtPlayerInstance.getCurrentTime.mock.invocationCallOrder[0]);

    fireEvent.click(seekForward);
    expect(mockYtPlayerInstance.seekTo).toHaveBeenNthCalledWith(2, 42.5, true);
    await act(async () => {
      capturedOptions?.events?.onStateChange?.({ target: mockYtPlayerInstance, data: 5 });
    });
    expect(mockYtPlayerInstance.seekTo).toHaveBeenCalledTimes(2);
  });

  it('AT-Y01 & AT-Y04: does NOT load iframe_api when embed=false (MADE_FOR_KIDS / NOT_EMBEDDABLE) and renders watchUrl with rel=noopener only', async () => {
    mockedStartLessonPlayback.mockResolvedValueOnce({
      sourceType: 'YOUTUBE',
      youtube: {
        videoId: 'dQw4w9WgXcQ',
        embed: false,
        reason: 'MADE_FOR_KIDS',
        watchUrl: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
      },
    });

    renderYoutubePlayer();

    const watchLink = await screen.findByRole('link', { name: /Mở trên YouTube/i });
    expect(watchLink).toHaveAttribute('href', 'https://www.youtube.com/watch?v=dQw4w9WgXcQ');
    expect(watchLink.getAttribute('rel')).toBe('noopener');
    expect(watchLink.getAttribute('rel')).not.toContain('noreferrer');
    expect(screen.getByText(/Made for Kids/i)).toBeInTheDocument();
    expect(
      document.querySelector(`script[src="${YOUTUBE_IFRAME_API_URL}"]`)
    ).toBeNull();
  });

  it('AT-Y03: maps YouTube onError codes 2, 5, 100, 101, 150, 153 to clear messages', async () => {
    installMockYoutubeGlobal();

    const errorCases: Array<{ code: number; pattern: RegExp }> = [
      { code: 2, pattern: /Link không hợp lệ/i },
      { code: 5, pattern: /Trình duyệt không phát được video này/i },
      { code: 100, pattern: /Video không tồn tại hoặc đã bị đặt riêng tư/i },
      { code: 101, pattern: /Chủ video không cho phép nhúng/i },
      { code: 150, pattern: /Chủ video không cho phép nhúng/i },
      { code: 153, pattern: /Thiếu Referer/i },
    ];

    for (const testCase of errorCases) {
      capturedOptions = null;
      const view = renderYoutubePlayer();

      await waitFor(() => {
        expect(capturedOptions).not.toBeNull();
      });

      await act(async () => {
        capturedOptions?.events?.onError?.({
          target: mockYtPlayerInstance,
          data: testCase.code,
        });
      });

      expect(screen.getByText(testCase.pattern)).toBeInTheDocument();
      view.unmount();
    }
  });
});
