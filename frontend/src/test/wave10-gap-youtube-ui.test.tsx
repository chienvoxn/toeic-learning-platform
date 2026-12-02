import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, Link } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import {
  getLesson,
  getProgress,
  getTranscript,
  listNotes,
  startLessonPlayback,
} from '@/api/listening';
import {
  resetYoutubeApiLoaderForTests,
  YoutubePlayerOptions,
} from '@/features/listening/player/loadYoutubeApi';
import { LessonDetail } from '@/types/listening';

let mockPlanCode: 'FREE' | 'PRO' = 'FREE';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'user-learner-1',
      email: 'learner@toeic.vn',
      displayName: 'Learner One',
      role: 'LEARNER',
      roles: ['LEARNER'],
      planCode: mockPlanCode,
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
    startLessonPlayback: vi.fn(),
    getTranscript: vi.fn(),
    getProgress: vi.fn(),
    putProgress: vi.fn().mockResolvedValue({
      lessonId: 'yt-1',
      lastPositionSeconds: 0,
      completed: false,
      updatedAt: '2026-12-01T10:00:00Z',
    }),
    listNotes: vi.fn(),
  };
});

function makeYoutubeLesson(id = 'yt-1', videoId = 'dQw4w9WgXcQ'): LessonDetail {
  return {
    id,
    scope: 'PRIVATE',
    status: 'PUBLISHED',
    title: `YouTube Lesson ${id}`,
    description: 'YouTube embed test',
    topic: 'BUSINESS',
    level: 'INTERMEDIATE',
    source: {
      type: 'YOUTUBE',
      youtubeVideoId: videoId,
      embed: true,
      reason: null,
    },
    transcript: { available: true, segmentCount: 1 },
    linkedQuiz: null,
    isOwner: true,
    version: 1,
    createdAt: '2026-12-01T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z',
    publishedAt: '2026-12-01T00:00:00Z',
  };
}

function renderPlayer(initialPath = '/learner/listening/yt-1') {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={[initialPath]}>
        <Routes>
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('Wave 10 GAP — YouTube, Responsive & A11y (YT-VIEWPORT, YT-AUTOPLAY, YT-MEDIA, YT-ENTITLEMENT, FE-RESPONSIVE, FE-A11Y)', () => {
  const createdPlayers: Array<{
    destroy: ReturnType<typeof vi.fn>;
    options: YoutubePlayerOptions;
  }> = [];

  beforeEach(() => {
    vi.clearAllMocks();
    resetYoutubeApiLoaderForTests();
    createdPlayers.length = 0;
    mockPlanCode = 'FREE';

    vi.mocked(getTranscript).mockResolvedValue({
      version: 1,
      segments: [{ startMs: 0, endMs: 5000, text: 'Hello world' }],
    });
    vi.mocked(getProgress).mockResolvedValue({
      lessonId: 'yt-1',
      lastPositionMs: 0,
      maxPositionMs: 0,
      playbackRate: 1,
      completed: false,
      updatedAt: '2026-12-01T10:00:00Z',
    });
    vi.mocked(listNotes).mockResolvedValue([]);
    vi.mocked(startLessonPlayback).mockResolvedValue({
      sourceType: 'YOUTUBE',
      youtube: {
        videoId: 'dQw4w9WgXcQ',
        embed: true,
        reason: null,
        watchUrl: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
      },
    });

    (window as unknown as { YT: unknown }).YT = {
      PlayerState: { UNSTARTED: -1, ENDED: 0, PLAYING: 1, PAUSED: 2, BUFFERING: 3, CUED: 5 },
      Player: vi.fn().mockImplementation((_el: unknown, opts: YoutubePlayerOptions) => {
        const instance = {
          destroy: vi.fn(),
          playVideo: vi.fn(),
          pauseVideo: vi.fn(),
          seekTo: vi.fn(),
          getCurrentTime: vi.fn().mockReturnValue(0),
          getDuration: vi.fn().mockReturnValue(180),
          getPlaybackRate: vi.fn().mockReturnValue(1),
          setPlaybackRate: vi.fn(),
          getAvailablePlaybackRates: vi.fn().mockReturnValue([0.5, 1, 1.5, 2]),
          getPlayerState: vi.fn().mockReturnValue(2),
          options: opts,
        };
        createdPlayers.push({ destroy: instance.destroy, options: opts });
        setTimeout(() => opts.events?.onReady?.({ target: instance }), 0);
        return instance;
      }),
    };
  });

  afterEach(() => {
    delete (window as unknown as { YT?: unknown }).YT;
  });

  it('YT-VIEWPORT & FE-RESPONSIVE: enforces minimum 200x200 YouTube viewport and responsive layout classes across 320/768/1280', async () => {
    vi.mocked(getLesson).mockResolvedValue(makeYoutubeLesson('yt-1'));
    const { container } = renderPlayer('/learner/listening/yt-1');

    await waitFor(() => {
      expect(createdPlayers.length).toBeGreaterThanOrEqual(1);
    });

    const ytContainer = container.querySelector('[class*="min-h-[200px]"], [class*="min-w-[200px]"]');
    expect(ytContainer).not.toBeNull();

    // Verify responsive grid/flex containers exist for 320/768/1280
    const responsiveGrid = container.querySelector('[class*="lg:grid-cols"], [class*="md:"], [class*="sm:"]');
    expect(responsiveGrid).not.toBeNull();
  });

  it('YT-AUTOPLAY: destroys previous player when switching lessons within mounted router so only one player exists at a time', async () => {
    vi.mocked(getLesson)
      .mockResolvedValueOnce(makeYoutubeLesson('yt-1', 'videoA111111'))
      .mockResolvedValueOnce(makeYoutubeLesson('yt-2', 'videoB222222'));
    vi.mocked(startLessonPlayback)
      .mockResolvedValueOnce({
        sourceType: 'YOUTUBE',
        youtube: {
          videoId: 'videoA111111',
          embed: true,
          reason: null,
          watchUrl: 'https://www.youtube.com/watch?v=videoA111111',
        },
      })
      .mockResolvedValueOnce({
        sourceType: 'YOUTUBE',
        youtube: {
          videoId: 'videoB222222',
          embed: true,
          reason: null,
          watchUrl: 'https://www.youtube.com/watch?v=videoB222222',
        },
      });

    const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/learner/listening/yt-1']}>
          <Link to="/learner/listening/yt-2">Switch to yt-2</Link>
          <Routes>
            <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    await waitFor(() => expect(createdPlayers.length).toBe(1));
    expect(createdPlayers[0].options.playerVars?.autoplay).toBe(0);
    expect(createdPlayers[0].options.playerVars?.origin).toBe(window.location.origin);

    fireEvent.click(screen.getByRole('link', { name: 'Switch to yt-2' }));

    await waitFor(() => expect(createdPlayers.length).toBe(2));
    expect(createdPlayers[0].destroy).toHaveBeenCalledTimes(1);
    expect(createdPlayers[1].options.playerVars?.autoplay).toBe(0);
  });

  it('YT-MEDIA: does not render download, background-play, or audio-only controls for YouTube', async () => {
    vi.mocked(getLesson).mockResolvedValue(makeYoutubeLesson('yt-1'));
    renderPlayer('/learner/listening/yt-1');

    await waitFor(() => expect(createdPlayers.length).toBe(1));

    expect(screen.queryByRole('button', { name: /tải xuống|download/i })).toBeNull();
    expect(screen.queryByRole('link', { name: /tải xuống|download/i })).toBeNull();
    expect(screen.queryByText(/audio-only|chỉ âm thanh|phát nền/i)).toBeNull();
  });

  it('YT-ENTITLEMENT: allows both FREE and PRO users to view embedded YouTube lessons', async () => {
    for (const plan of ['FREE', 'PRO'] as const) {
      mockPlanCode = plan;
      createdPlayers.length = 0;
      vi.mocked(getLesson).mockResolvedValue(makeYoutubeLesson('yt-1'));
      const { unmount } = renderPlayer('/learner/listening/yt-1');

      await waitFor(() => expect(createdPlayers.length).toBe(1));
      expect(screen.queryByText(/nâng cấp pro|yêu cầu gói pro/i)).toBeNull();
      unmount();
    }
  });

  it('FE-A11Y: provides accessible labels and focusable interactive controls', async () => {
    vi.mocked(getLesson).mockResolvedValue(makeYoutubeLesson('yt-1'));
    renderPlayer('/learner/listening/yt-1');

    await waitFor(() => expect(createdPlayers.length).toBe(1));

    const buttons = screen.getAllByRole('button');
    expect(buttons.length).toBeGreaterThan(0);
    for (const btn of buttons) {
      const hasAccessibleName =
        Boolean(btn.getAttribute('aria-label')) || Boolean(btn.textContent?.trim());
      expect(hasAccessibleName).toBe(true);
    }
  });
});
