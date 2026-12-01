import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningExercisePage } from '@/pages/learner/listening/ListeningExercisePage';
import { ExerciseResultPage } from '@/pages/learner/listening/ExerciseResultPage';
import * as exerciseApi from '@/api/listeningExercises';
import { ApiError } from '@/types/api';

const mockUseAuth = vi.fn();
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockUseAuth(),
}));

function makeClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
}

describe('ListeningExercisePage & ExerciseResultPage (10D-4a)', () => {
  beforeEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    window.localStorage.clear();
    window.sessionStorage.clear();
    mockUseAuth.mockReturnValue({
      isAuthenticated: true,
      user: { userId: 'u1', email: 'learner@test.com' },
    });
  });

  afterEach(() => {
    cleanup();
  });

  it('starts new attempt (201), strips any leaked answer fields, and submits summary only', async () => {
    vi.spyOn(exerciseApi, 'startExerciseAttempt').mockResolvedValue({
      created: true,
      attempt: {
        attemptId: 'att-1',
        status: 'IN_PROGRESS',
        expiresAt: '2026-12-02T10:00:00Z',
        totalQuestions: 2,
        questions: [
          {
            position: 1,
            prompt: 'What is the main topic?',
            options: { A: 'Budget', B: 'Schedule', C: 'Hiring' },
            startMs: 0,
            endMs: 5000,
            // @ts-expect-error test defensive stripping
            correctChoice: 'B',
            explanation: 'Secret explanation',
          },
          {
            position: 2,
            prompt: 'Where is the meeting?',
            options: { A: 'Room A', B: 'Room B', C: 'Lobby', D: 'Cafe' },
            startMs: null,
            endMs: null,
          },
        ],
      },
    });

    const submitSpy = vi.spyOn(exerciseApi, 'submitExerciseAttempt').mockResolvedValue({
      attemptId: 'att-1',
      status: 'SUBMITTED',
      correctCount: 1,
      totalQuestions: 2,
      scorePercent: 50,
      submittedAt: '2026-12-01T10:05:00Z',
    });

    const client = makeClient();
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/lesson-1']}>
          <Routes>
            <Route path="/learner/listening/exercises/:lessonId" element={<ListeningExercisePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('Lần làm mới')).toBeInTheDocument();
    expect(screen.getByText(/What is the main topic\?/)).toBeInTheDocument();
    expect(screen.queryByText(/Secret explanation/)).not.toBeInTheDocument();
    // Question 1 has 3 options (no D)
    expect(screen.queryByLabelText(/D\./)).toBeInTheDocument(); // only from Q2

    fireEvent.click(screen.getByLabelText(/A\. Budget/));
    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài' }));

    expect(await screen.findByText('Đã nộp bài tập')).toBeInTheDocument();
    expect(screen.getByText('50%')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Xem chi tiết đáp án' })).toHaveAttribute(
      'href',
      '/learner/listening/exercises/attempts/att-1',
    );
    expect(submitSpy).toHaveBeenCalledWith('att-1', {
      answers: [
        { position: 1, choice: 'A' },
        { position: 2, choice: null },
      ],
    });
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });

  it('shows resumed badge when start returns 200 (created=false)', async () => {
    vi.spyOn(exerciseApi, 'startExerciseAttempt').mockResolvedValue({
      created: false,
      attempt: {
        attemptId: 'att-2',
        status: 'IN_PROGRESS',
        expiresAt: '2026-12-02T10:00:00Z',
        totalQuestions: 1,
        questions: [
          {
            position: 1,
            prompt: 'Q1',
            options: { A: '1', B: '2', C: '3' },
            startMs: null,
            endMs: null,
          },
        ],
      },
    });

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/lesson-1']}>
          <Routes>
            <Route path="/learner/listening/exercises/:lessonId" element={<ListeningExercisePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('Đang tiếp tục lần làm trước')).toBeInTheDocument();
  });

  it.each([
    [404, 'NOT_FOUND', undefined, /không còn tồn tại/i],
    [429, 'RATE_LIMITED', 45, /45 giây/i],
    [503, 'DEPENDENCY_UNAVAILABLE', undefined, /Hệ thống nội dung chưa phản hồi/i],
  ])('renders error alert for start status %s', async (status, code, retryAfterSeconds, expected) => {
    vi.spyOn(exerciseApi, 'startExerciseAttempt').mockRejectedValue(
      new ApiError(status, 'err', { code, retryAfterSeconds }),
    );

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/lesson-1']}>
          <Routes>
            <Route path="/learner/listening/exercises/:lessonId" element={<ListeningExercisePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(expected);
  });

  it('handles 409 ATTEMPT_EXPIRED on submit with restart button', async () => {
    vi.spyOn(exerciseApi, 'startExerciseAttempt').mockResolvedValue({
      created: true,
      attempt: {
        attemptId: 'att-exp',
        status: 'IN_PROGRESS',
        expiresAt: '2026-12-02T10:00:00Z',
        totalQuestions: 1,
        questions: [
          { position: 1, prompt: 'Q1', options: { A: '1', B: '2', C: '3' }, startMs: null, endMs: null },
        ],
      },
    });
    vi.spyOn(exerciseApi, 'submitExerciseAttempt').mockRejectedValue(
      new ApiError(409, 'Expired', { code: 'ATTEMPT_EXPIRED' }),
    );

    render(
      <QueryClientProvider client={makeClient()}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/lesson-1']}>
          <Routes>
            <Route path="/learner/listening/exercises/:lessonId" element={<ListeningExercisePage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    await screen.findByText('Lần làm mới');
    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Lần làm đã hết hạn, hãy bắt đầu lại.');
    expect(screen.getByRole('button', { name: 'Bắt đầu lại' })).toBeInTheDocument();
  });

  it.each([404, 401, 503])('AT-X44: clears cached attempt details when revalidation returns %s', async (status) => {
    const client = makeClient();
    const detailSpy = vi
      .spyOn(exerciseApi, 'getExerciseAttempt')
      .mockResolvedValueOnce({
        attemptId: 'att-1',
        status: 'SUBMITTED',
        lessonId: 'lesson-1',
        lessonTitle: 'Lesson 1',
        startedAt: '2026-12-01T09:00:00Z',
        submittedAt: '2026-12-01T09:10:00Z',
        correctCount: 1,
        totalQuestions: 1,
        scorePercent: 100,
        questions: [
          {
            position: 1,
            prompt: 'Q1',
            options: { A: 'Yes', B: 'No', C: 'Maybe' },
            startMs: null,
            endMs: null,
            chosen: 'A',
            correctChoice: 'A',
            isCorrect: true,
            explanation: 'Plain text explanation',
          },
        ],
      })
      .mockRejectedValueOnce(new ApiError(status, 'Access check failed'));

    vi.spyOn(exerciseApi, 'getExerciseHistory').mockResolvedValue({
      items: [
        {
          attemptId: 'att-1',
          lessonId: 'lesson-1',
          lessonTitle: 'Lesson 1',
          correctCount: 1,
          totalQuestions: 1,
          scorePercent: 100,
          submittedAt: '2026-12-01T09:10:00Z',
        },
      ],
      total: 1,
      page: 0,
      size: 20,
    });

    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/attempts/att-1']}>
          <Routes>
            <Route
              path="/learner/listening/exercises/attempts/:attemptId"
              element={<ExerciseResultPage />}
            />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText(/Plain text explanation/)).toBeInTheDocument();
    const queryKey = ['listening-exercise-attempt', 'att-1', 'u1'];
    const query = client.getQueryCache().find({ queryKey });
    expect(query?.state.data).toBeDefined();
    await act(() => client.refetchQueries({ queryKey }));

    await waitFor(() => {
      expect(screen.queryByText(/Plain text explanation/)).not.toBeInTheDocument();
      expect(query?.state.data).toBeUndefined();
      expect(client.getQueryData(queryKey)).toBeUndefined();
    });
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Xem chi tiết' })).toBeInTheDocument();
    expect(detailSpy).toHaveBeenCalledTimes(2);
  });

  it.each([
    [400, 'VALIDATION_FAILED', /Dữ liệu không hợp lệ/],
    [409, 'ALREADY_SUBMITTED', /Bài làm đã được nộp/],
    [413, 'PAYLOAD_TOO_LARGE', /16 KiB/],
  ])('renders a submit error for status %s', async (status, code, message) => {
    vi.spyOn(exerciseApi, 'startExerciseAttempt').mockResolvedValue({
      created: true,
      attempt: {
        attemptId: 'att-1', status: 'IN_PROGRESS', expiresAt: '2026-12-02T10:00:00Z', totalQuestions: 1,
        questions: [{ position: 1, prompt: 'Q1', options: { A: '1', B: '2', C: '3' }, startMs: null, endMs: null }],
      },
    });
    vi.spyOn(exerciseApi, 'submitExerciseAttempt').mockRejectedValue(new ApiError(status, 'Error', { code }));
    render(
      <MemoryRouter initialEntries={['/learner/listening/exercises/lesson-1']}>
        <Routes>
          <Route path="/learner/listening/exercises/:lessonId" element={<ListeningExercisePage />} />
        </Routes>
      </MemoryRouter>,
    );
    fireEvent.click(await screen.findByRole('button', { name: 'Nộp bài' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  });

  it('keeps only history summaries and resets pagination on lesson filter', async () => {
    vi.spyOn(exerciseApi, 'getExerciseAttempt').mockRejectedValue(new ApiError(404, 'Not found'));
    const history = vi.spyOn(exerciseApi, 'getExerciseHistory').mockImplementation(async (params) => ({
      items: [{
        attemptId: 'history-1', lessonId: 'lesson-1', lessonTitle: params?.lessonId ? 'Filtered lesson' : `Page ${params?.page} lesson`,
        correctCount: 1, totalQuestions: 2, scorePercent: 50, submittedAt: '2026-12-01T00:00:00Z',
      }],
      total: 21, page: params?.page ?? 0, size: 20,
    }));
    render(
      <MemoryRouter initialEntries={['/learner/listening/exercises/attempts/unavailable']}>
        <Routes>
          <Route path="/learner/listening/exercises/attempts/:attemptId" element={<ExerciseResultPage />} />
        </Routes>
      </MemoryRouter>,
    );
    expect(await screen.findByText('Page 0 lesson')).toBeInTheDocument();
    expect(screen.getByText('1/2 (50%)')).toBeInTheDocument();
    expect(screen.queryByText('Chi tiết từng câu')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Sau' }));
    expect(await screen.findByText('Page 1 lesson')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sau' })).toBeDisabled();
    fireEvent.change(screen.getByLabelText('Lọc theo mã bài nghe'), { target: { value: 'lesson-1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Lọc' }));
    expect(await screen.findByText('Filtered lesson')).toBeInTheDocument();
    expect(history).toHaveBeenLastCalledWith({ lessonId: 'lesson-1', page: 0 });
  });

  it.each(['account switch', 'logout'])('AT-X44: %s hides old answers and purges the previous account query', async (action) => {
    const client = makeClient();
    vi.spyOn(exerciseApi, 'getExerciseAttempt').mockResolvedValueOnce({
      attemptId: 'att-1', status: 'SUBMITTED', lessonId: 'lesson-1', lessonTitle: 'Lesson',
      startedAt: '2026-12-01T09:00:00Z', submittedAt: '2026-12-01T09:10:00Z',
      correctCount: 1, totalQuestions: 1, scorePercent: 100,
      questions: [{ position: 1, prompt: 'Question', options: { A: 'Yes', B: 'No', C: 'Maybe' },
        startMs: null, endMs: null, chosen: 'A', correctChoice: 'A', isCorrect: true, explanation: '<b>Private answer</b>' }],
    }).mockRejectedValue(new ApiError(404, 'Not found'));
    vi.spyOn(exerciseApi, 'getExerciseHistory').mockResolvedValue({ items: [], total: 0, page: 0, size: 20 });
    const storageWrite = vi.spyOn(Storage.prototype, 'setItem');
    const page = () => (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/learner/listening/exercises/attempts/att-1']}>
          <Routes>
            <Route path="/learner/listening/exercises/attempts/:attemptId" element={<ExerciseResultPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );
    const view = render(page());
    expect(await screen.findByText(/<b>Private answer<\/b>/)).toBeInTheDocument();
    mockUseAuth.mockReturnValue(action === 'logout'
      ? { isAuthenticated: false, user: null }
      : { isAuthenticated: true, user: { userId: 'u2' } });
    view.rerender(page());
    expect(screen.queryByText(/Private answer/)).not.toBeInTheDocument();
    await waitFor(() => expect(client.getQueryData(['listening-exercise-attempt', 'att-1', 'u1'])).toBeUndefined());
    mockUseAuth.mockReturnValue({ isAuthenticated: true, user: { userId: 'u1' } });
    view.rerender(page());
    expect(screen.queryByText(/Private answer/)).not.toBeInTheDocument();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(storageWrite).not.toHaveBeenCalled();
  });
});
