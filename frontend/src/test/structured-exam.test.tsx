import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import type { AttemptView } from '@/types/attempt';
import { CatalogPage } from '@/pages/public/CatalogPage';
import { ExamScreenPage } from '@/pages/exam/ExamScreenPage';

vi.mock('@/lib/api-client', () => ({ apiRequest: vi.fn() }));
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({ isAuthenticated: true, user: { userId: 'learner' } }),
}));

const testId = '11111111-1111-4111-8111-111111111111';
const examSet = {
  testId, title: 'Đề TOEIC mẫu', slug: 'toeic-demo', tier: 'FREE', revision: 1, requiredPlan: 'FREE',
  totalQuestions: 200, suggestedMinutes: 120,
  parts: [6, 25, 39, 30, 30, 16, 54].map((questionCount, index) => ({
    part: index + 1, questionCount, suggestedMinutes: [5, 10, 15, 15, 15, 10, 50][index],
  })),
};
const api = vi.mocked(apiRequest);
const path = '/ms/v1/attempts/a';
const attempt: AttemptView = {
  id: 'a', quizId: null, testId, testTitle: examSet.title, mode: 'PART', parts: [2, 7],
  durationMinutes: 5, totalQuestions: 2, total: 2, status: 'IN_PROGRESS', correct: null,
  createdAt: '2026-12-18T00:00:00Z', resumable: true,
  progress: { currentPosition: 1, elapsedSeconds: 298, clientRevision: 3 },
  sections: [
    { part: 2, firstPosition: 1, lastPosition: 1, groups: [] },
    { part: 7, firstPosition: 2, lastPosition: 2, groups: [{
      id: 'group-7', position: 1, kind: 'single', questionIds: ['q2'], documents: [
        { id: 'reading', position: 1, kind: 'table', body: 'Departure   Arrival', altText: null, mediaId: null, mediaContentType: null },
        { id: 'audio', position: 2, kind: 'audio', body: 'Private transcript', altText: null, mediaId: 'clip', mediaContentType: 'audio/mpeg' },
      ],
    }] },
  ],
  questions: [2, 7].map((part, index) => ({
    id: `q${index + 1}`, position: index + 1, part, examPosition: part === 2 ? 7 : 147,
    prompt: `Question in Part ${part}`, choices: { A: 'First', B: 'Second', C: 'Third' },
    selectedChoice: null, correct: null, explanation: null,
  })),
};

function renderRoute(url: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[url]}>
        <Routes>
          <Route path="/quizzes" element={<CatalogPage />} />
          <Route path="/exam/:attemptId" element={<ExamScreenPage />} />
          <Route path="/learner/results/:id" element={<p>Đã chấm bài</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

async function openConfig() {
  renderRoute('/quizzes');
  fireEvent.click(screen.getByRole('button', { name: 'Bộ đề' }));
  fireEvent.click(await screen.findByRole('link', { name: 'Cấu hình lượt thi' }));
  return screen.findByLabelText('Thời gian (phút)') as Promise<HTMLInputElement>;
}

describe('structured exam contract', () => {
  beforeEach(() => {
    localStorage.clear();
    api.mockReset();
    api.mockImplementation(async (endpoint, options) => {
      if (endpoint === '/ms/v1/contents/quizzes') return [];
      if (endpoint.startsWith('/ms/v1/contents/exam-sets?')) {
        return { items: [examSet], page: 0, size: 20, totalElements: 1, totalPages: 1 };
      }
      if (endpoint.endsWith(testId)) return examSet;
      if (endpoint === '/api/v1/memberships/me') return { planCode: 'FREE', maxPracticePerDay: 10 };
      if (endpoint === '/ms/v1/attempts' && !options?.method) return [];
      if (endpoint === path) return attempt;
      if (endpoint === `${path}/progress`) return JSON.parse(String(options?.body));
      if (endpoint === `${path}/answers/q2`) return {};
      if (endpoint === `${path}/submit`) return { ...attempt, status: 'GRADED' };
      throw new Error(`Unexpected request: ${endpoint}`);
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it('defaults to Full and validates duration and non-empty Part selection', async () => {
    const duration = await openConfig();
    expect(duration).toHaveValue(120);
    expect(screen.getByText('Tổng số câu: 200')).toBeVisible();
    expect(await screen.findByText(/10\/10/)).toBeVisible();
    fireEvent.click(screen.getByLabelText('Theo Part'));
    fireEvent.click(screen.getByRole('button', { name: 'Bắt đầu làm bài' }));
    expect(await screen.findByText('Chọn ít nhất một Part.')).toBeVisible();
    fireEvent.click(screen.getByLabelText('P7 · 54 câu'));
    fireEvent.click(screen.getByLabelText('P2 · 25 câu'));
    expect(screen.getByText('Tổng số câu: 79')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Dùng thời gian gợi ý (60 phút)' }));
    expect(duration).toHaveValue(60);
    fireEvent.change(duration, { target: { value: '7.5' } });
    fireEvent.click(screen.getByRole('button', { name: 'Bắt đầu làm bài' }));
    expect(await screen.findByText('Nhập thời gian từ 5 đến 120 phút, theo bước 5 phút.')).toBeVisible();
    expect(api.mock.calls.some(([, options]) => options?.method === 'POST')).toBe(false);
  });

  it.each([5, 120])('accepts %i minutes, reuses a UUID on network retry and explains quota', async (minutes) => {
    const handle = api.getMockImplementation()!;
    const requests: RequestInit[] = [];
    api.mockImplementation(async (endpoint, options) => {
      if (endpoint !== '/ms/v1/attempts' || options?.method !== 'POST') return handle(endpoint, options);
      requests.push(options);
      if (requests.length === 1) throw new TypeError('offline');
      throw new ApiError(429, 'quota');
    });
    const duration = await openConfig();
    fireEvent.change(duration, { target: { value: String(minutes) } });
    fireEvent.click(screen.getByRole('button', { name: 'Bắt đầu làm bài' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Thử bắt đầu lại' }));
    expect(await screen.findByText('Bạn đã hết lượt luyện thi hôm nay.')).toBeVisible();
    expect(JSON.parse(String(requests[0].body))).toEqual({
      testId, parts: [1, 2, 3, 4, 5, 6, 7], durationMinutes: minutes,
    });
    const key = new Headers(requests[0].headers).get('Idempotency-Key');
    expect(key).toMatch(/^[a-f\d-]{36}$/i);
    expect(new Headers(requests[1].headers).get('Idempotency-Key')).toBe(key);
  });

  it('resumes, navigates by Part, then retries timed submission after a network error', async () => {
    vi.useFakeTimers();
    const handle = api.getMockImplementation()!;
    let submitted = 0;
    api.mockImplementation(async (endpoint, options) => {
      if (endpoint === `${path}/submit` && submitted++ === 0) throw new TypeError('network');
      return handle(endpoint, options);
    });
    renderRoute('/exam/a');
    await act(() => vi.advanceTimersByTimeAsync(50));
    await act(() => vi.advanceTimersByTimeAsync(50));
    expect(screen.getByText('00:02')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Part 7 (0/1)' }));
    expect(screen.getByText('Question in Part 7')).toBeVisible();
    expect(screen.getByText('Departure Arrival')).toBeVisible();
    expect(screen.queryByText('Private transcript')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Phát audio' })).toBeVisible();
    fireEvent.click(screen.getByRole('radio', { name: /First/ }));
    expect(screen.getByRole('button', { name: 'Part 7 (1/1)' })).toBeVisible();
    expect(api.mock.calls.some(([endpoint]) => endpoint.includes('/media/'))).toBe(false);
    const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    fireEvent(document, new Event('visibilitychange'));
    await act(() => vi.advanceTimersByTimeAsync(2_000));
    expect(screen.getByText('00:02')).toBeVisible();
    visibility.mockReturnValue('visible');
    fireEvent(document, new Event('visibilitychange'));
    await act(() => vi.advanceTimersByTimeAsync(2_000));
    const writes = api.mock.calls.filter(([, options]) => options?.method);
    const finalWrites = writes.slice(-2);
    expect(finalWrites.map(([endpoint]) => endpoint)).toEqual([`${path}/progress`, `${path}/submit`]);
    expect(writes.some(([endpoint]) => endpoint === `${path}/answers/q2`)).toBe(true);
    expect(JSON.parse(String(finalWrites[0][1]?.body))).toMatchObject({ elapsedSeconds: 300, currentPosition: 2 });
    expect(JSON.parse(String(finalWrites[1][1]?.body))).toEqual({ reason: 'TIME_LIMIT' });
    expect(screen.getByRole('radio', { name: /First/ })).toBeDisabled();
    await act(async () => { window.dispatchEvent(new Event('online')); });
    expect(screen.getByText('Đã chấm bài')).toBeVisible();
    expect(submitted).toBe(2);
  });

  it('shows the Part 1 instruction, all four choices and the audio bar', async () => {
    const handle = api.getMockImplementation()!;
    api.mockImplementation(async (endpoint, options) => endpoint !== path ? handle(endpoint, options) : ({
      ...attempt,
      progress: { currentPosition: 1, elapsedSeconds: 0, clientRevision: 0 },
      parts: [1],
      sections: [{ ...attempt.sections![1], part: 1, firstPosition: 1, lastPosition: 1 }],
      questions: [{
        ...attempt.questions[1], position: 1, part: 1, examPosition: 1, groupId: 'group-7',
        choices: { A: 'Statement (A)', B: 'Statement (B)', C: 'Statement (C)', D: 'Statement (D)' },
      }],
      totalQuestions: 1,
      total: 1,
    }));
    renderRoute('/exam/a');
    expect(await screen.findByText('Nghe 4 phát biểu và chọn phát biểu mô tả đúng bức ảnh.')).toBeVisible();
    expect(screen.getAllByRole('radio')).toHaveLength(4);
    expect(screen.getByRole('slider', { name: 'Vị trí phát audio' })).toBeVisible();
    expect(screen.queryByText('Private transcript')).not.toBeInTheDocument();
  });

  it('keeps the same audio element when moving within a listening group', async () => {
    const handle = api.getMockImplementation()!;
    api.mockImplementation(async (endpoint, options) => endpoint !== path ? handle(endpoint, options) : ({
      ...attempt,
      progress: { currentPosition: 1, elapsedSeconds: 0, clientRevision: 0 },
      parts: [3],
      sections: [{
        part: 3, firstPosition: 1, lastPosition: 2,
        groups: [{ ...attempt.sections![1].groups[0], questionIds: ['q1', 'q2'] }],
      }],
      questions: attempt.questions.map((question, index) => ({
        ...question, part: 3, groupId: 'group-7', prompt: `Listening question ${index + 1}`,
      })),
    }));
    const { container } = renderRoute('/exam/a');
    expect(await screen.findByText('Listening question 1')).toBeVisible();
    const audio = container.querySelector('audio');
    expect(audio).not.toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Câu tiếp theo' }));
    expect(screen.getByText('Listening question 2')).toBeVisible();
    expect(container.querySelector('audio')).toBe(audio);
  });

  it('keeps the existing legacy catalog entry point available', async () => {
    renderRoute('/quizzes');
    await waitFor(() => expect(api).toHaveBeenCalledWith('/ms/v1/contents/quizzes'));
    expect(screen.getByRole('button', { name: 'Quiz theo Part' })).toHaveAttribute('aria-pressed', 'true');
  });

  it.each([false, true])('submits after a progress 422 (early submit rejection: %s)', async (early) => {
    vi.useFakeTimers();
    const handle = api.getMockImplementation()!;
    let submissions = 0;
    api.mockImplementation(async (endpoint, options) => {
      if (endpoint === `${path}/progress` && submissions === 0) {
        throw new ApiError(422, 'Invalid attempt progress');
      }
      if (endpoint === `${path}/submit`) {
        expect(JSON.parse(String(options?.body))).toEqual({ reason: 'TIME_LIMIT' });
        submissions++;
        if (early && submissions === 1) throw new ApiError(422, 'Time limit not reached');
      }
      return handle(endpoint, options);
    });
    renderRoute('/exam/a');
    await act(() => vi.advanceTimersByTimeAsync(100));
    await act(() => vi.advanceTimersByTimeAsync(2000));
    expect(submissions).toBe(1);
    if (early) {
      expect(screen.getByText(/Máy chủ chưa xác nhận đã hết giờ/)).toBeVisible();
      await act(() => vi.advanceTimersByTimeAsync(3000));
    }
    expect(screen.getByText('Đã chấm bài')).toBeVisible();
    expect(submissions).toBe(early ? 2 : 1);
  });

  it('keeps the legacy timeout advisory without submitting the quiz', async () => {
    vi.useFakeTimers();
    const handle = api.getMockImplementation()!;
    api.mockImplementation(async (endpoint, options) => {
      if (endpoint === path) return {
        ...attempt, testId: undefined, quizId: 'legacy', durationMinutes: undefined, progress: null,
      };
      if (endpoint === '/ms/v1/contents/quizzes/legacy') return {};
      return handle(endpoint, options);
    });
    renderRoute('/exam/a');
    await act(() => vi.advanceTimersByTimeAsync(100));
    await act(() => vi.advanceTimersByTimeAsync(15 * 60_000));
    expect(screen.getByText('Hết giờ tham khảo — Bạn vẫn có thể tiếp tục làm bài.')).toBeVisible();
    expect(api.mock.calls.some(([endpoint]) => endpoint === `${path}/submit`)).toBe(false);
  });
});
