import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor, act, cleanup } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import {
  clearMediaPlayback,
  createNote,
  deleteNote,
  getLesson,
  getProgress,
  getTranscript,
  listNotes,
  putProgress,
  putTranscript,
  startLessonPlayback,
  updateNote,
} from '@/api/listening';
import { playbackRegistry } from '@/features/listening/playbackSession';
import { ApiError } from '@/types/api';
import {
  LessonDetail,
  LessonTranscript,
  ListeningNote,
  ListeningProgress,
} from '@/types/listening';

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
    putTranscript: vi.fn(),
    startLessonPlayback: vi.fn(),
    clearMediaPlayback: vi.fn(),
    getProgress: vi.fn(),
    putProgress: vi.fn(),
    listNotes: vi.fn(),
    createNote: vi.fn(),
    updateNote: vi.fn(),
    deleteNote: vi.fn(),
  };
});

function renderPlayer(lessonId = 'lesson-mp4-1', cachedProgress?: ListeningProgress) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
  if (cachedProgress) {
    queryClient.setQueryData(['listening', 'progress', 'detail', lessonId], cachedProgress);
  }
  const view = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[`/learner/listening/${lessonId}`]}>
        <Routes>
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
          <Route path="/learner/listening" element={<div>Thư viện</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
  return { ...view, queryClient };
}

const sampleMp4Lesson: LessonDetail = {
  id: 'lesson-mp4-1',
  scope: 'PRIVATE',
  status: 'PUBLISHED',
  title: 'Bài nghe Part 3 MP4',
  description: 'Luyện nghe hội thoại',
  topic: 'OFFICE',
  level: 'INTERMEDIATE',
  source: {
    type: 'UPLOAD',
    media: { mediaId: 'media-1', sizeBytes: 10_485_760, faststart: true },
  },
  transcript: { available: true, segmentCount: 2 },
  linkedQuiz: null,
  isOwner: true,
  version: 2,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  publishedAt: '2026-12-01T00:00:00Z',
};

const sampleTranscript: LessonTranscript = {
  version: 2,
  segments: [
    { startMs: 0, endMs: 5000, text: 'Hello <script>alert(1)</script> world' },
    { startMs: 5000, endMs: 12000, text: 'Second line of transcript' },
  ],
};

const sampleNotes: ListeningNote[] = [
  {
    noteId: 'note-1',
    lessonId: 'lesson-mp4-1',
    positionMs: 8000,
    body: 'Từ vựng cần nhớ',
    version: 0,
    createdAt: '2026-12-01T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z',
  },
];

describe('Wave 10B-4: ListeningPlayerPage MP4 (AT-P21..P23, progress, transcript, notes, A-B loop)', () => {
  const mockedGetLesson = vi.mocked(getLesson);
  const mockedGetTranscript = vi.mocked(getTranscript);
  const mockedPutTranscript = vi.mocked(putTranscript);
  const mockedStartLessonPlayback = vi.mocked(startLessonPlayback);
  const mockedClearMediaPlayback = vi.mocked(clearMediaPlayback);
  const mockedGetProgress = vi.mocked(getProgress);
  const mockedPutProgress = vi.mocked(putProgress);
  const mockedListNotes = vi.mocked(listNotes);
  const mockedCreateNote = vi.mocked(createNote);
  const mockedUpdateNote = vi.mocked(updateNote);
  const mockedDeleteNote = vi.mocked(deleteNote);

  beforeEach(() => {
    vi.clearAllMocks();
    mockedGetLesson.mockResolvedValue(sampleMp4Lesson);
    mockedGetTranscript.mockResolvedValue(sampleTranscript);
    mockedStartLessonPlayback.mockResolvedValue({
      sourceType: 'UPLOAD',
      stream: {
        url: '/ms/v1/contents/listening/media/media-1/stream',
        credential: 'COOKIE',
        expiresAt: '2026-12-01T00:05:00.000Z',
        renewAfter: '2026-12-01T00:04:00.000Z',
      },
    });
    mockedClearMediaPlayback.mockResolvedValue(undefined);
    mockedGetProgress.mockRejectedValue(
      new ApiError(404, 'Not found', { code: 'NOT_FOUND', details: null })
    );
    mockedPutProgress.mockImplementation(async (lessonId, body) => ({
      lessonId,
      lastPositionMs: body.lastPositionMs,
      maxPositionMs: body.maxPositionMs,
      completed: Boolean(body.ended),
      playbackRate: body.playbackRate,
      updatedAt: '2026-12-01T00:01:00.000Z',
    }));
    mockedListNotes.mockResolvedValue(sampleNotes);
    mockedCreateNote.mockImplementation(async (lessonId, body) => ({
      noteId: 'note-new',
      lessonId,
      positionMs: body.positionMs ?? null,
      body: body.body,
      version: 0,
      createdAt: '2026-12-01T00:01:00Z',
      updatedAt: '2026-12-01T00:01:00Z',
    }));
    mockedUpdateNote.mockImplementation(async (noteId, body) => ({
      noteId,
      lessonId: 'lesson-mp4-1',
      positionMs: body.positionMs ?? null,
      body: body.body,
      version: body.version + 1,
      createdAt: '2026-12-01T00:01:00Z',
      updatedAt: '2026-12-01T00:02:00Z',
    }));
    mockedDeleteNote.mockResolvedValue(undefined);
  });

  afterEach(async () => {
    cleanup();
    await playbackRegistry.stopAll();
    vi.clearAllTimers();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('AT-F02: handles 404 not found and 410 unavailable lesson states without infinite loop', async () => {
    mockedGetLesson.mockRejectedValueOnce(
      new ApiError(404, 'Not found', { code: 'NOT_FOUND', details: null })
    );
    const first = renderPlayer('missing-id');
    await waitFor(() => {
      expect(screen.getAllByText('Không tìm thấy bài nghe').length).toBeGreaterThan(0);
    });
    expect(mockedStartLessonPlayback).not.toHaveBeenCalled();
    first.unmount();

    mockedGetLesson.mockRejectedValueOnce(
      new ApiError(410, 'Gone', { code: 'LESSON_UNAVAILABLE', details: null })
    );
    renderPlayer('gone-id');
    await waitFor(() => {
      expect(screen.getAllByText('Bài nghe không còn khả dụng').length).toBeGreaterThan(0);
    });
    expect(mockedGetLesson).toHaveBeenCalledTimes(2);
    expect(mockedStartLessonPlayback).not.toHaveBeenCalled();
  });

  it('AT-P21, AT-P22, AT-P23 & unmount: renews without resetting src, recovers video error keeping currentTime, handles 410, and calls stop() on unmount', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date('2026-12-01T00:00:00.000Z'));

    mockedStartLessonPlayback
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD',
        stream: {
          url: '/ms/v1/contents/listening/media/media-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:05:00.000Z',
          renewAfter: '2026-12-01T00:04:00.000Z',
        },
      })
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD',
        stream: {
          url: '/ms/v1/contents/listening/media/media-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:09:00.000Z',
          renewAfter: '2026-12-01T00:08:00.000Z',
        },
      })
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD',
        stream: {
          url: '/ms/v1/contents/listening/media/media-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:14:00.000Z',
          renewAfter: '2026-12-01T00:13:00.000Z',
        },
      });

    const { unmount } = renderPlayer();

    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    await waitFor(() => {
      expect(videoEl.getAttribute('src')).toBe('/ms/v1/contents/listening/media/media-1/stream');
    });

    const loadSpy = vi.fn();
    videoEl.load = loadSpy;
    Object.defineProperty(videoEl, 'readyState', { value: 1, configurable: true });
    Object.defineProperty(videoEl, 'duration', { value: 240, configurable: true });

    const srcSetterCalls: string[] = [];
    const descriptor = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
    Object.defineProperty(videoEl, 'src', {
      configurable: true,
      get() {
        return descriptor?.get?.call(this) ?? '';
      },
      set(val: string) {
        srcSetterCalls.push(val);
        descriptor?.set?.call(this, val);
      },
    });

    // AT-P21: advance to renewAfter (240s) -> renews once without resetting src
    await act(async () => {
      await vi.advanceTimersByTimeAsync(240_000);
    });
    expect(mockedStartLessonPlayback).toHaveBeenCalledTimes(2);
    expect(srcSetterCalls).toHaveLength(0);

    // AT-P22: video error at t=63.4s -> recover(), re-assign src, seek back to ~63.4s
    videoEl.currentTime = 63.4;
    await act(async () => {
      fireEvent.error(videoEl);
      await vi.advanceTimersByTimeAsync(1100);
    });

    expect(mockedStartLessonPlayback).toHaveBeenCalledTimes(3);
    expect(srcSetterCalls).toContain('/ms/v1/contents/listening/media/media-1/stream');
    expect(Math.abs(videoEl.currentTime - 63.4)).toBeLessThanOrEqual(1);

    // Unmount -> calls stop() -> clearMediaPlayback('media-1')
    unmount();
    await waitFor(() => {
      expect(mockedClearMediaPlayback).toHaveBeenCalledWith('media-1');
    });
  });

  it('AT-P23: 410 during recovery shows unavailable state without infinite loop', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date('2026-12-01T00:00:00.000Z'));

    mockedStartLessonPlayback.mockReset();
    mockedStartLessonPlayback
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD',
        stream: {
          url: '/ms/v1/contents/listening/media/media-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:05:00.000Z',
          renewAfter: '2026-12-01T00:04:00.000Z',
        },
      })
      .mockRejectedValueOnce(
        new ApiError(410, 'Lesson unavailable', { code: 'LESSON_UNAVAILABLE', details: null })
      );

    renderPlayer();
    const videoEl2 = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    await waitFor(() => {
      expect(videoEl2.getAttribute('src')).toBe('/ms/v1/contents/listening/media/media-1/stream');
    });

    await act(async () => {
      fireEvent.error(videoEl2);
      await vi.advanceTimersByTimeAsync(1100);
    });

    await waitFor(() => {
      expect(screen.getAllByText(/không còn khả dụng/i).length).toBeGreaterThan(0);
    });
    expect(mockedStartLessonPlayback).toHaveBeenCalledTimes(2);
  });

  it('does not save when leaving before saved progress has loaded', async () => {
    mockedGetProgress.mockReturnValueOnce(new Promise(() => {}));
    const { unmount } = renderPlayer();
    const videoEl = await screen.findByTestId('listening-video-element');
    expect(mockedGetProgress).toHaveBeenCalledWith('lesson-mp4-1');
    fireEvent.loadedMetadata(videoEl);
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    fireEvent(document, new Event('visibilitychange'));
    fireEvent(window, new Event('pagehide'));
    unmount();
    expect(mockedPutProgress).not.toHaveBeenCalled();
  });

  it('preserves unread progress after a 503 and saves once playback advances', async () => {
    mockedGetProgress.mockRejectedValueOnce(
      new ApiError(503, 'Unavailable', { code: 'DEPENDENCY_UNAVAILABLE', details: null })
    );
    const { queryClient } = renderPlayer();
    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    await waitFor(() => {
      expect(queryClient.getQueryState(['listening', 'progress', 'detail', 'lesson-mp4-1'])?.status)
        .toBe('error');
    });
    fireEvent.loadedMetadata(videoEl);
    fireEvent.pause(videoEl);
    fireEvent(window, new Event('pagehide'));
    expect(mockedPutProgress).not.toHaveBeenCalled();

    fireEvent.playing(videoEl);
    videoEl.currentTime = 7;
    fireEvent.timeUpdate(videoEl);
    await waitFor(() => expect(mockedPutProgress).toHaveBeenCalledWith('lesson-mp4-1', {
      lastPositionMs: 7000,
      maxPositionMs: 7000,
      playbackRate: 1,
      ended: false,
    }));
  });

  it('saves on pagehide after a first playback when getProgress returned 404', async () => {
    const { queryClient } = renderPlayer();
    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    await waitFor(() => {
      expect(queryClient.getQueryData(['listening', 'progress', 'detail', 'lesson-mp4-1'])).toBeNull();
    });
    fireEvent.loadedMetadata(videoEl);
    fireEvent.playing(videoEl);
    videoEl.currentTime = 12;
    fireEvent(window, new Event('pagehide'));
    expect(mockedPutProgress).toHaveBeenCalledTimes(1);
    expect(mockedPutProgress).toHaveBeenNthCalledWith(1, 'lesson-mp4-1', {
      lastPositionMs: 12_000,
      maxPositionMs: 12_000,
      playbackRate: 1,
      ended: false,
    });
  });

  it('restores the cached MP4 rate in the selector and saves a manual rate on pagehide', async () => {
    const cachedProgress: ListeningProgress = {
      lessonId: 'lesson-mp4-1',
      lastPositionMs: 32_000,
      maxPositionMs: 40_000,
      completed: false,
      playbackRate: 1.5,
      updatedAt: '2026-12-01T00:00:00Z',
    };
    mockedGetProgress.mockResolvedValueOnce(cachedProgress);
    renderPlayer('lesson-mp4-1', cachedProgress);
    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    const rateSelect = await screen.findByRole('combobox', { name: 'Tốc độ phát' });
    await waitFor(() => expect(rateSelect).toBeEnabled());
    Object.defineProperty(videoEl, 'readyState', { value: 1, configurable: true });
    Object.defineProperty(videoEl, 'duration', { value: 120, configurable: true });
    fireEvent.loadedMetadata(videoEl);
    expect(videoEl.currentTime).toBe(32);
    expect(videoEl.playbackRate).toBe(1.5);
    expect(rateSelect).toHaveValue('1.5');

    fireEvent.change(rateSelect, { target: { value: '2' } });
    expect(videoEl.playbackRate).toBe(2);
    expect(rateSelect).toHaveValue('2');
    videoEl.currentTime = 35;
    fireEvent(window, new Event('pagehide'));
    expect(mockedPutProgress).toHaveBeenCalledTimes(1);
    expect(mockedPutProgress).toHaveBeenNthCalledWith(1, 'lesson-mp4-1', {
      lastPositionMs: 35_000,
      maxPositionMs: 40_000,
      playbackRate: 2,
      ended: false,
    });
  });

  it('resumes from saved progress, throttles periodic saves to >=15s, saves on pause/ended/tab-hidden, and handles 503 without interrupting playback', async () => {
    let nowMs = 100_000;
    vi.spyOn(Date, 'now').mockImplementation(() => nowMs);

    const savedProgress: ListeningProgress = {
      lessonId: 'lesson-mp4-1',
      lastPositionMs: 32_000,
      maxPositionMs: 40_000,
      completed: false,
      playbackRate: 1.5,
      updatedAt: '2026-12-01T00:00:00Z',
    };
    mockedGetProgress.mockResolvedValueOnce(savedProgress);

    renderPlayer();

    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    await waitFor(() => {
      expect(videoEl.getAttribute('src')).toBe('/ms/v1/contents/listening/media/media-1/stream');
    });

    Object.defineProperty(videoEl, 'readyState', { value: 1, configurable: true });
    Object.defineProperty(videoEl, 'duration', { value: 120, configurable: true });
    fireEvent.loadedMetadata(videoEl);

    await waitFor(() => {
      expect(videoEl.currentTime).toBe(32);
    });
    expect(videoEl.playbackRate).toBe(1.5);
    expect(mockedPutProgress, JSON.stringify(mockedPutProgress.mock.calls)).not.toHaveBeenCalled();

    // The first timeupdate during playback saves the position, including the saved high-water mark.
    fireEvent.playing(videoEl);
    videoEl.currentTime = 35;
    fireEvent.timeUpdate(videoEl);
    await waitFor(() => expect(mockedPutProgress).toHaveBeenCalledTimes(1));
    expect(mockedPutProgress).toHaveBeenNthCalledWith(1, 'lesson-mp4-1', {
      lastPositionMs: 35_000,
      maxPositionMs: 40_000,
      playbackRate: 1.5,
      ended: false,
    });
    expect((mockedPutProgress.mock.calls[0][1] as unknown as Record<string, unknown>).userId).toBeUndefined();

    // An update just below the 15s boundary is throttled.
    nowMs += 14_999;
    videoEl.currentTime = 45;
    fireEvent.timeUpdate(videoEl);
    expect(mockedPutProgress).toHaveBeenCalledTimes(1);

    // At 15s the next update saves and increases maxPositionMs.
    nowMs += 1;
    videoEl.currentTime = 51;
    fireEvent.timeUpdate(videoEl);
    await waitFor(() => expect(mockedPutProgress).toHaveBeenCalledTimes(2));
    expect(mockedPutProgress).toHaveBeenNthCalledWith(2, 'lesson-mp4-1', {
      lastPositionMs: 51_000,
      maxPositionMs: 51_000,
      playbackRate: 1.5,
      ended: false,
    });

    // 503 on pause does NOT interrupt playback and retains latest values for retry
    mockedPutProgress.mockRejectedValueOnce(
      new ApiError(503, 'Unavailable', { code: 'DEPENDENCY_UNAVAILABLE', details: null })
    );
    const pauseSpy = vi.spyOn(videoEl, 'pause').mockImplementation(() => {});
    videoEl.currentTime = 55;
    fireEvent.pause(videoEl);
    await waitFor(() => {
      expect(screen.getByText(/Tạm thời chưa đồng bộ được tiến độ/i)).toBeInTheDocument();
    });
    expect(pauseSpy).not.toHaveBeenCalled();
    expect(mockedPutProgress).toHaveBeenNthCalledWith(3, 'lesson-mp4-1', {
      lastPositionMs: 55_000,
      maxPositionMs: 55_000,
      playbackRate: 1.5,
      ended: false,
    });

    // Tab hidden retries and succeeds
    fireEvent.playing(videoEl);
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    videoEl.currentTime = 58;
    fireEvent(document, new Event('visibilitychange'));
    await waitFor(() => {
      expect(screen.queryByText(/Tạm thời chưa đồng bộ được tiến độ/i)).not.toBeInTheDocument();
    });
    expect(mockedPutProgress).toHaveBeenCalledTimes(4);
    expect(mockedPutProgress).toHaveBeenNthCalledWith(4, 'lesson-mp4-1', {
      lastPositionMs: 58_000,
      maxPositionMs: 58_000,
      playbackRate: 1.5,
      ended: false,
    });

    // Ended saves with ended: true
    videoEl.currentTime = 120;
    fireEvent.ended(videoEl);
    await waitFor(() => expect(mockedPutProgress).toHaveBeenCalledTimes(5));
    expect(mockedPutProgress).toHaveBeenNthCalledWith(5, 'lesson-mp4-1', {
      lastPositionMs: 120_000,
      maxPositionMs: 120_000,
      playbackRate: 1.5,
      ended: true,
    });
  });

  it('renders plain-text transcript safely (no XSS), seeks via click, edits SRT with STALE_VERSION reload, manages notes & LIMIT_REACHED, and supports A-B loop outside player', async () => {
    renderPlayer();

    const videoEl = (await screen.findByTestId('listening-video-element')) as HTMLVideoElement;
    Object.defineProperty(videoEl, 'duration', { value: 120, configurable: true });

    // Transcript plain-text XSS safety
    await waitFor(() => {
      expect(screen.getByText('Hello <script>alert(1)</script> world')).toBeInTheDocument();
    });
    expect(document.querySelector('script')).toBeNull();

    // Click transcript segment to seek
    fireEvent.click(screen.getByRole('button', { name: /Tua tới 00:05/i }));
    expect(videoEl.currentTime).toBe(5);

    // A-B loop controls are OUTSIDE the video element container
    const videoContainer = videoEl.parentElement!;
    const loopRegion = screen.getByRole('region', { name: /lặp đoạn A-B/i });
    expect(videoContainer.contains(loopRegion)).toBe(false);

    // Set A at 5s, B at 10s, enable loop, advance timeupdate to 10.5s -> loops back to 5s
    fireEvent.click(screen.getByRole('button', { name: /Đặt điểm lặp A/i }));
    videoEl.currentTime = 10;
    fireEvent.timeUpdate(videoEl);
    fireEvent.click(screen.getByRole('button', { name: /Đặt điểm lặp B/i }));
    fireEvent.click(screen.getByRole('button', { name: /Bật lặp A-B/i }));
    videoEl.currentTime = 10.5;
    fireEvent.timeUpdate(videoEl);
    expect(videoEl.currentTime).toBe(5);

    // Transcript editor + STALE_VERSION reload
    fireEvent.click(screen.getByRole('button', { name: /Sửa transcript/i }));
    const editorInput = screen.getByLabelText('Nội dung SRT / VTT');
    fireEvent.change(editorInput, {
      target: { value: '1\n00:00:01,000 --> 00:00:03,000\nUpdated segment' },
    });

    mockedPutTranscript
      .mockRejectedValueOnce(
        new ApiError(409, 'Stale', { code: 'STALE_VERSION', details: null })
      )
      .mockResolvedValueOnce({
        version: 4,
        segments: [{ startMs: 1000, endMs: 3000, text: 'Updated segment' }],
      });

    const saveTranscriptButton = screen.getByRole('button', { name: /Lưu transcript/i });
    fireEvent.click(saveTranscriptButton);
    const reloadTranscriptButton = await screen.findByRole('button', { name: /Tải lại phiên bản mới nhất/i });
    expect(saveTranscriptButton).toBeDisabled();
    expect(mockedPutTranscript).toHaveBeenNthCalledWith(1, 'lesson-mp4-1', {
      version: 2,
      segments: [{ startMs: 1000, endMs: 3000, text: 'Updated segment' }],
    });

    mockedGetTranscript.mockResolvedValueOnce({
      version: 3,
      segments: [{ startMs: 0, endMs: 4000, text: 'Reloaded segment' }],
    });
    fireEvent.click(reloadTranscriptButton);
    await waitFor(() => expect(saveTranscriptButton).toBeEnabled());
    expect(mockedGetTranscript).toHaveBeenCalledTimes(2);

    fireEvent.click(saveTranscriptButton);
    await waitFor(() => {
      expect(mockedPutTranscript).toHaveBeenNthCalledWith(2, 'lesson-mp4-1', {
        version: 3,
        segments: [{ startMs: 1000, endMs: 3000, text: 'Updated segment' }],
      });
    });
    expect(await screen.findByRole('button', { name: /Tua tới .*Updated segment/i })).toBeInTheDocument();
    expect(mockedPutTranscript).toHaveBeenCalledTimes(2);

    // Notes: click timestamp to seek, create note, LIMIT_REACHED, edit note, delete note
    fireEvent.click(screen.getByRole('button', { name: /Tua tới mốc 00:08/i }));
    expect(videoEl.currentTime).toBe(8);

    const noteTextarea = screen.getByLabelText('Thêm ghi chú cá nhân') as HTMLTextAreaElement;
    expect(noteTextarea.maxLength).toBe(2000);

    fireEvent.change(noteTextarea, { target: { value: 'Ghi chú mới' } });
    fireEvent.click(screen.getByRole('button', { name: /Lưu ghi chú/i }));
    await waitFor(() => {
      expect(mockedCreateNote).toHaveBeenCalledWith('lesson-mp4-1', {
        positionMs: 8000,
        body: 'Ghi chú mới',
      });
      expect(noteTextarea).toHaveValue('');
      expect(noteTextarea).toBeEnabled();
    });

    mockedCreateNote.mockRejectedValueOnce(
      new ApiError(409, 'Limit reached', { code: 'LIMIT_REACHED', details: null })
    );
    fireEvent.change(noteTextarea, { target: { value: 'Vượt giới hạn' } });
    fireEvent.click(screen.getByRole('button', { name: /Lưu ghi chú/i }));
    await waitFor(() => {
      expect(screen.getByText(/đạt giới hạn số lượng tối đa/i)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Sửa ghi chú' }));
    const editArea = screen.getByLabelText('Nội dung chỉnh sửa ghi chú');
    fireEvent.change(editArea, { target: { value: 'Đã chỉnh sửa' } });
    fireEvent.click(screen.getByRole('button', { name: 'Cập nhật' }));
    await waitFor(() => {
      expect(mockedUpdateNote).toHaveBeenCalledWith('note-1', {
        version: 0,
        positionMs: 8000,
        body: 'Đã chỉnh sửa',
      });
    });

    fireEvent.click(await screen.findByRole('button', { name: 'Xóa ghi chú' }));
    await waitFor(() => {
      expect(mockedDeleteNote).toHaveBeenCalledWith('note-1');
    });
  });
});
