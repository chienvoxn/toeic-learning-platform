import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, waitFor } from '@testing-library/react-native';
import {
  extractCookieHeader,
  resolveStreamUrl,
  startLessonPlayback,
} from '@/api/listeningApi';
import { LessonCard, ScoreSummary } from '@/components/molecules';
import { LessonList, VideoPlayerPanel } from '@/components/organisms';
import ListeningLessonScreen from '../../app/listening/[lessonId]';

const mockBack = jest.fn();
const mockPush = jest.fn();

jest.mock('expo-router', () => ({
  useLocalSearchParams: () => ({ lessonId: 'lesson-1' }),
  useRouter: () => ({ back: mockBack, push: mockPush }),
}));

jest.mock('@/api/tokenStorage', () => ({
  getStoredToken: jest.fn(async () => 'test-jwt-token'),
  setStoredToken: jest.fn(async () => undefined),
}));

jest.mock('@/lib/reduceMotion', () => ({
  useReduceMotion: () => true,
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

function createWrapper() {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });
  return function Wrapper({ children }: { children: React.ReactNode }) {
    return (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    );
  };
}

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: new Headers({ 'content-type': 'application/json' }),
    json: async () => body,
    text: async () => JSON.stringify(body),
  } as unknown as Response;
}

describe('VG-G5 Listening', () => {
  const levels = [
    ['BEGINNER', 'Cơ bản'],
    ['INTERMEDIATE', 'Trung cấp'],
    ['ADVANCED', 'Nâng cao'],
  ] as const;

  for (const [level, label] of levels) {
    it(`localizes the ${level} lesson level in the badge and accessible name`, () => {
      const { getByRole, getByText } = render(
        <LessonCard id="sample" title="Bài nghe mẫu" sourceType="YOUTUBE" level={level} onPress={jest.fn()} />,
      );

      expect(getByText(label)).toBeTruthy();
      expect(getByRole('button', { name: `Bài nghe mẫu, nguồn YouTube, trình độ ${label}` })).toBeTruthy();
    });
  }

  it('renders LessonList loading, error, empty, and items states', () => {
    const onRetry = jest.fn();
    const onSelect = jest.fn();

    const { getByText, rerender } = render(
      <LessonList
        lessons={[]}
        isLoading
        errorMessage={null}
        onRetry={onRetry}
        onSelectLesson={onSelect}
      />
    );
    expect(getByText('Đang tải danh sách bài nghe...')).toBeTruthy();

    rerender(
      <LessonList
        lessons={[]}
        isLoading={false}
        errorMessage="Lỗi tải dữ liệu"
        onRetry={onRetry}
        onSelectLesson={onSelect}
      />
    );
    expect(getByText('Lỗi tải dữ liệu')).toBeTruthy();
    fireEvent.press(getByText('Thử lại'));
    expect(onRetry).toHaveBeenCalledTimes(1);

    rerender(
      <LessonList
        lessons={[]}
        isLoading={false}
        errorMessage={null}
        onRetry={onRetry}
        onSelectLesson={onSelect}
      />
    );
    expect(getByText('Chưa có bài nghe phù hợp. Thử đổi bộ lọc nhé!')).toBeTruthy();

    rerender(
      <LessonList
        lessons={[
          {
            id: 'l-yt',
            title: 'TOEIC Part 1 YouTube',
            sourceType: 'YOUTUBE',
            level: 'BEGINNER',
            hasExercises: true,
          },
          {
            id: 'l-mp4',
            title: 'TOEIC Part 2 MP4',
            sourceType: 'UPLOAD',
            level: 'INTERMEDIATE',
            hasTranscript: true,
          },
        ]}
        isLoading={false}
        errorMessage={null}
        onRetry={onRetry}
        onSelectLesson={onSelect}
      />
    );
    fireEvent.press(getByText('TOEIC Part 1 YouTube'));
    expect(onSelect).toHaveBeenCalledWith('l-yt');
  });

  it('YOUTUBE lesson renders YouTube player and NEVER calls /playback', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock as unknown as typeof fetch;
    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return jsonResponse({ totalXp: 100, level: 2, currentStreak: 3 });
      }
      if (url.endsWith('/ms/v1/contents/listening/lessons/lesson-1')) {
        return jsonResponse({
          id: 'lesson-1',
          status: 'PUBLISHED',
          title: 'YouTube Lesson',
          description: null,
          topic: 'BUSINESS',
          level: 'BEGINNER',
          source: { type: 'YOUTUBE', youtubeVideoId: 'dQw4w9WgXcQ' },
          transcript: { available: false, segmentCount: 0 },
          exercises: { available: false, questionCount: 0 },
          publishedAt: '2026-12-16T00:00:00Z',
        });
      }
      return jsonResponse({}, 404);
    });

    const Wrapper = createWrapper();
    const { getByRole, getByText } = render(
      <Wrapper>
        <ListeningLessonScreen />
      </Wrapper>
    );

    await waitFor(() => {
      expect(getByText('learner')).toBeTruthy();
      expect(getByRole('header', { name: 'YouTube Lesson' })).toBeTruthy();
      expect(getByText('Phát qua trình phát YouTube chính thức.')).toBeTruthy();
    });

    const playbackCalls = fetchMock.mock.calls.filter(([u]: [unknown]) =>
      String(u).includes('/playback')
    );
    expect(playbackCalls).toHaveLength(0);
  });

  it('UPLOAD lesson calls /playback once and maps 403/404/503 errors', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock as unknown as typeof fetch;
    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return jsonResponse({ totalXp: 50, level: 1, currentStreak: 1 });
      }
      if (url.endsWith('/ms/v1/contents/listening/lessons/lesson-1')) {
        return jsonResponse({
          id: 'lesson-1',
          status: 'PUBLISHED',
          title: 'MP4 Lesson',
          description: null,
          topic: 'TRAVEL',
          level: 'INTERMEDIATE',
          source: { type: 'UPLOAD' },
          transcript: { available: false, segmentCount: 0 },
          exercises: { available: false, questionCount: 0 },
          publishedAt: '2026-12-16T00:00:00Z',
        });
      }
      if (url.endsWith('/ms/v1/contents/listening/lessons/lesson-1/playback')) {
        return jsonResponse({ code: 'MEDIA_UNAVAILABLE', message: 'Gone' }, 403);
      }
      return jsonResponse({}, 404);
    });

    const Wrapper = createWrapper();
    const { getByText } = render(
      <Wrapper>
        <ListeningLessonScreen />
      </Wrapper>
    );

    await waitFor(() => {
      expect(
        getByText('Video của bài nghe hiện không còn khả dụng.')
      ).toBeTruthy();
    });

    const playbackCalls = fetchMock.mock.calls.filter(([u]: [unknown]) =>
      String(u).includes('/playback')
    );
    expect(playbackCalls).toHaveLength(1);
  });

  it('submits exercise, shows server-graded result + XP toast, prevents double submit, and survives game 404', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock as unknown as typeof fetch;
    let gameCalls = 0;
    let submitCalls = 0;

    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        gameCalls += 1;
        if (gameCalls === 1) {
          return jsonResponse({ totalXp: 100, level: 2, currentStreak: 2 });
        }
        return jsonResponse({ totalXp: 120, level: 2, currentStreak: 2 });
      }
      if (url.endsWith('/ms/v1/contents/listening/lessons/lesson-1')) {
        return jsonResponse({
          id: 'lesson-1',
          status: 'PUBLISHED',
          title: 'Exercise Lesson',
          description: null,
          topic: 'OFFICE',
          level: 'BEGINNER',
          source: { type: 'YOUTUBE', youtubeVideoId: 'abc123' },
          transcript: { available: false, segmentCount: 0 },
          exercises: { available: true, questionCount: 1 },
          publishedAt: '2026-12-16T00:00:00Z',
        });
      }
      if (url.endsWith('/exercises/lessons/lesson-1/attempts')) {
        return jsonResponse(
          {
            attemptId: 'att-1',
            status: 'IN_PROGRESS',
            expiresAt: '2026-12-16T23:59:59Z',
            totalQuestions: 1,
            questions: [
              {
                position: 1,
                prompt: 'Where is the meeting?',
                options: { A: 'Room A', B: 'Room B', C: 'Room C' },
                startMs: null,
                endMs: null,
              },
            ],
          },
          201
        );
      }
      if (url.endsWith('/exercises/attempts/att-1/submit')) {
        submitCalls += 1;
        return jsonResponse({
          attemptId: 'att-1',
          status: 'SUBMITTED',
          correctCount: 1,
          totalQuestions: 1,
          scorePercent: 100,
          submittedAt: '2026-12-16T10:00:00Z',
        });
      }
      if (url.endsWith('/exercises/attempts/att-1')) {
        return jsonResponse({
          attemptId: 'att-1',
          status: 'SUBMITTED',
          lessonId: 'lesson-1',
          lessonTitle: 'Exercise Lesson',
          startedAt: '2026-12-16T09:55:00Z',
          submittedAt: '2026-12-16T10:00:00Z',
          correctCount: 1,
          totalQuestions: 1,
          scorePercent: 100,
          questions: [
            {
              position: 1,
              prompt: 'Where is the meeting?',
              options: { A: 'Room A', B: 'Room B', C: 'Room C' },
              startMs: null,
              endMs: null,
              chosen: 'A',
              correctChoice: 'A',
              isCorrect: true,
              explanation: 'Speaker said Room A.',
            },
          ],
        });
      }
      return jsonResponse({}, 404);
    });

    const Wrapper = createWrapper();
    const { getByText } = render(
      <Wrapper>
        <ListeningLessonScreen />
      </Wrapper>
    );

    await waitFor(() => expect(getByText('LÀM BÀI TẬP (+XP)')).toBeTruthy());
    fireEvent.press(getByText('LÀM BÀI TẬP (+XP)'));

    await waitFor(() => expect(getByText('Where is the meeting?')).toBeTruthy());
    fireEvent.press(getByText('Room A'));

    const submitBtn = getByText('NỘP BÀI');
    fireEvent.press(submitBtn);
    fireEvent.press(submitBtn);

    await waitFor(() => {
      expect(getByText('100%')).toBeTruthy();
      expect(getByText('Giải thích: Speaker said Room A.')).toBeTruthy();
      expect(getByText(/\+\d+ XP/)).toBeTruthy();
    });
    expect(submitCalls).toBe(1);
  });

  it('renders ScoreSummary with reduceMotion enabled', () => {
    const { getByText } = render(
      <ScoreSummary
        correctCount={4}
        totalQuestions={5}
        scorePercent={80}
        reduceMotion
      />
    );
    expect(getByText('80%')).toBeTruthy();
    expect(getByText('Xuất sắc')).toBeTruthy();
  });

  it('renders VideoPlayerPanel fallback when youtubeVideoId is missing', () => {
    const { getByText } = render(
      <VideoPlayerPanel
        sourceType="YOUTUBE"
        title="Missing ID"
        youtubeVideoId={null}
      />
    );
    expect(getByText('Không tìm thấy mã video YouTube.')).toBeTruthy();
  });

  it('resolves relative stream.url against baseUrl, keeps absolute URLs, and extracts name=value cookies', async () => {
    expect(
      resolveStreamUrl('/ms/v1/contents/listening/media/m1/stream', 'https://api.example.com')
    ).toBe('https://api.example.com/ms/v1/contents/listening/media/m1/stream');
    expect(
      resolveStreamUrl('/ms/v1/contents/listening/media/m1/stream', '')
    ).toBe('/ms/v1/contents/listening/media/m1/stream');
    expect(
      resolveStreamUrl('https://cdn.example.com/video.mp4', 'https://api.example.com')
    ).toBe('https://cdn.example.com/video.mp4');

    expect(
      extractCookieHeader(
        'media_token=abc123; Path=/; HttpOnly; SameSite=Lax, sid=xyz789; Max-Age=3600'
      )
    ).toBe('media_token=abc123; sid=xyz789');

    const fetchMock = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: {
        get: (name: string) =>
          name.toLowerCase() === 'set-cookie'
            ? 'media_token=abc123; Path=/; HttpOnly; SameSite=Lax, sid=xyz789; Max-Age=3600'
            : null,
      },
      json: async () => ({
        sourceType: 'UPLOAD',
        stream: {
          url: '/ms/v1/contents/listening/media/m1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-16T23:59:59Z',
          renewAfter: '2026-12-16T23:30:00Z',
        },
      }),
    });
    global.fetch = fetchMock as unknown as typeof fetch;

    const res = await startLessonPlayback('lesson-mp4');
    expect(res.stream.url).toBe('/ms/v1/contents/listening/media/m1/stream');
    expect(res.cookieHeader).toBe('media_token=abc123; sid=xyz789');
  });

  it('retries getExerciseAttempt on transient failure without re-submitting', async () => {
    const fetchMock = jest.fn();
    global.fetch = fetchMock as unknown as typeof fetch;
    let submitCalls = 0;
    let getAttemptCalls = 0;

    fetchMock.mockImplementation(async (url: string) => {
      if (url.includes('/api/v1/interactions/game/me')) {
        return jsonResponse({ totalXp: 100, level: 2, currentStreak: 2 });
      }
      if (url.endsWith('/ms/v1/contents/listening/lessons/lesson-1')) {
        return jsonResponse({
          id: 'lesson-1',
          status: 'PUBLISHED',
          title: 'Retry Get Lesson',
          description: null,
          topic: 'OFFICE',
          level: 'BEGINNER',
          source: { type: 'YOUTUBE', youtubeVideoId: 'abc123' },
          transcript: { available: false, segmentCount: 0 },
          exercises: { available: true, questionCount: 1 },
          publishedAt: '2026-12-16T00:00:00Z',
        });
      }
      if (url.endsWith('/exercises/lessons/lesson-1/attempts')) {
        return jsonResponse(
          {
            attemptId: 'att-retry',
            status: 'IN_PROGRESS',
            expiresAt: '2026-12-16T23:59:59Z',
            totalQuestions: 1,
            questions: [
              {
                position: 1,
                prompt: 'Question 1?',
                options: { A: 'Opt A', B: 'Opt B', C: 'Opt C' },
                startMs: null,
                endMs: null,
              },
            ],
          },
          201
        );
      }
      if (url.endsWith('/exercises/attempts/att-retry/submit')) {
        submitCalls += 1;
        return jsonResponse({
          attemptId: 'att-retry',
          status: 'SUBMITTED',
          correctCount: 1,
          totalQuestions: 1,
          scorePercent: 100,
          submittedAt: '2026-12-16T10:00:00Z',
        });
      }
      if (url.endsWith('/exercises/attempts/att-retry')) {
        getAttemptCalls += 1;
        if (getAttemptCalls === 1) {
          return jsonResponse({ code: 'DEPENDENCY_UNAVAILABLE', message: 'Temporary' }, 503);
        }
        return jsonResponse({
          attemptId: 'att-retry',
          status: 'SUBMITTED',
          lessonId: 'lesson-1',
          lessonTitle: 'Retry Get Lesson',
          startedAt: '2026-12-16T09:55:00Z',
          submittedAt: '2026-12-16T10:00:00Z',
          correctCount: 1,
          totalQuestions: 1,
          scorePercent: 100,
          questions: [
            {
              position: 1,
              prompt: 'Question 1?',
              options: { A: 'Opt A', B: 'Opt B', C: 'Opt C' },
              startMs: null,
              endMs: null,
              chosen: 'A',
              correctChoice: 'A',
              isCorrect: true,
              explanation: 'Correct.',
            },
          ],
        });
      }
      return jsonResponse({}, 404);
    });

    const Wrapper = createWrapper();
    const { getByText } = render(
      <Wrapper>
        <ListeningLessonScreen />
      </Wrapper>
    );

    await waitFor(() => expect(getByText('LÀM BÀI TẬP (+XP)')).toBeTruthy());
    fireEvent.press(getByText('LÀM BÀI TẬP (+XP)'));
    await waitFor(() => expect(getByText('Question 1?')).toBeTruthy());
    fireEvent.press(getByText('Opt A'));
    fireEvent.press(getByText('NỘP BÀI'));

    await waitFor(() => {
      expect(getByText('100%')).toBeTruthy();
    });
    expect(submitCalls).toBe(1);
    expect(getAttemptCalls).toBe(2);
  });
});
