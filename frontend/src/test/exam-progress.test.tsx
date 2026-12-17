import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getResumeProgress, useExamProgress } from '@/features/exam/useExamProgress';
import { ExamLayout } from '@/layouts/ExamLayout';
import { apiRequest } from '@/lib/api-client';
import { ExamScreenPage } from '@/pages/exam/ExamScreenPage';
import type { AttemptView } from '@/types/attempt';

vi.mock('@/lib/api-client', () => ({ apiRequest: vi.fn() }));
vi.mock('@/features/auth/AuthContext', () => ({ useAuth: () => ({ isAuthenticated: true }) }));

const saved = { currentPosition: 2, elapsedSeconds: 75, clientRevision: 3 };
const attempt: AttemptView = {
  id: 'resume-attempt',
  quizId: 'resume-quiz',
  status: 'IN_PROGRESS',
  correct: null,
  total: 2,
  createdAt: '2026-12-18T00:00:00Z',
  progress: saved,
  resumable: true,
  questions: [1, 2].map((position) => ({
    id: `q${position}`,
    position,
    prompt: `Question ${position}`,
    choices: { A: 'First', B: 'Second' },
    selectedChoice: position === 2 ? 'B' : null,
    correct: null,
    explanation: null,
  })),
};
const endpoint = '/ms/v1/attempts/resume-attempt/progress';
const api = vi.mocked(apiRequest);

function renderExam() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[`/exam/${attempt.id}`]}>
        <Routes>
          <Route path="/exam" element={<ExamLayout />}>
            <Route path=":attemptId" element={<ExamScreenPage />} />
          </Route>
          <Route path="/learner/dashboard" element={<p>Dashboard</p>} />
          <Route path="/learner/history" element={<p>History</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('exam progress', () => {
  beforeEach(() => {
    localStorage.clear();
    api.mockReset();
    api.mockImplementation(async (path, options) =>
      path === endpoint ? JSON.parse(String(options?.body)) : attempt
    );
  });
  afterEach(() => vi.useRealTimers());

  it('saves changed position and elapsed within ten seconds, then flushes on pagehide', async () => {
    vi.useFakeTimers();
    const { rerender } = renderHook(({ position, elapsed }) =>
      useExamProgress(attempt.id, position, elapsed, saved, saved), {
      initialProps: { position: 2, elapsed: 75 },
    });
    rerender({ position: 1, elapsed: 82 });
    await act(() => vi.advanceTimersByTimeAsync(8000));
    expect(api).toHaveBeenCalledTimes(1);
    expect(api).toHaveBeenLastCalledWith(endpoint, expect.objectContaining({
      method: 'PUT',
      body: JSON.stringify({ currentPosition: 1, elapsedSeconds: 82, clientRevision: 4 }),
    }));
    rerender({ position: 2, elapsed: 83 });
    await act(async () => {
      window.dispatchEvent(new Event('pagehide'));
    });
    expect(api).toHaveBeenCalledTimes(2);
    expect(api).toHaveBeenLastCalledWith(endpoint, expect.objectContaining({
      keepalive: true,
      body: JSON.stringify({ currentPosition: 2, elapsedSeconds: 83, clientRevision: 5 }),
    }));
  });

  it('recovers an offline draft, syncs on reconnect, and prefers a newer server revision', async () => {
    api.mockRejectedValueOnce(new TypeError('offline'));
    const { result, rerender } = renderHook(({ position, elapsed }) =>
      useExamProgress(attempt.id, position, elapsed, saved, saved), {
      initialProps: { position: 2, elapsed: 75 },
    });
    rerender({ position: 1, elapsed: 78 });
    await act(async () => result.current.flush(true));
    expect(result.current.status).toBe('offline');
    const local = { currentPosition: 1, elapsedSeconds: 78, clientRevision: 4 };
    expect(getResumeProgress(attempt)).toEqual(local);
    const newer = { ...saved, clientRevision: 5 };
    expect(getResumeProgress({ ...attempt, progress: newer })).toEqual(newer);
    await act(async () => { window.dispatchEvent(new Event('online')); });
    expect(result.current.status).toBe('idle');
    expect(localStorage.getItem(`toeic-exam-progress:${attempt.id}`)).toBeNull();
  });

  it('queues structured elapsed until the observed server checkpoint allows it', async () => {
    vi.useFakeTimers();
    const draft = { ...saved, elapsedSeconds: 78, clientRevision: 4 };
    const { result, rerender } = renderHook((elapsed: number) =>
      useExamProgress(attempt.id, 2, elapsed, saved, saved, undefined, true), { initialProps: 75 }
    );
    rerender(78);
    await act(async () => {
      expect(await result.current.flush(true)).toBe('waiting');
    });
    expect(api).not.toHaveBeenCalled();
    expect(getResumeProgress(attempt)).toEqual(draft);
    await act(() => vi.advanceTimersByTimeAsync(3000));
    await act(async () => result.current.flush(true));
    expect(api).toHaveBeenCalledTimes(1);
    expect(api).toHaveBeenCalledWith(endpoint, expect.objectContaining({ body: JSON.stringify(draft) }));
  });

  it('syncs a structured draft after a minute offline and a reload', async () => {
    vi.useFakeTimers();
    api.mockRejectedValueOnce(new TypeError('offline'));
    const first = renderHook((elapsed: number) =>
      useExamProgress(attempt.id, 2, elapsed, saved, saved, undefined, true), { initialProps: 75 }
    );
    await act(() => vi.advanceTimersByTimeAsync(60_000));
    first.rerender(135);
    await act(async () => first.result.current.flush(true));
    expect(first.result.current.status).toBe('offline');
    api.mockRejectedValueOnce(new TypeError('offline'));
    first.unmount();
    await act(async () => {});

    const restored = getResumeProgress(attempt);
    const draft = { ...saved, elapsedSeconds: 135, clientRevision: 4 };
    expect(restored).toEqual(draft);
    api.mockClear();
    const reloaded = renderHook(() =>
      useExamProgress(attempt.id, 2, 135, restored, saved, undefined, true)
    );
    await act(async () => reloaded.result.current.flush(true));
    expect(api).toHaveBeenCalledTimes(1);
    expect(api).toHaveBeenCalledWith(endpoint, expect.objectContaining({ body: JSON.stringify(draft) }));
    expect(localStorage.getItem(`toeic-exam-progress:${attempt.id}`)).toBeNull();
  });

  it('shows the expiry state for a direct link and returns to history without writing progress', async () => {
    api.mockImplementation(async () => ({ ...attempt, resumable: false }));
    renderExam();

    expect(await screen.findByText('Lượt làm bài đã hết hạn tiếp tục')).toBeInTheDocument();
    expect(screen.queryByText('Question 1')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Về lịch sử luyện thi' }));
    expect(await screen.findByText('History')).toBeInTheDocument();
    expect(api.mock.calls.filter(([path]) => path === endpoint)).toHaveLength(0);
  });

  it('restores question, time and answer and saves when the learner confirms exit', async () => {
    renderExam();
    expect(await screen.findByText(/Đã khôi phục bài làm: câu 2, đã làm\s+01:15/)).toBeInTheDocument();
    expect(screen.getByText('13:45')).toBeInTheDocument();
    expect(screen.getByText('Question 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Câu 2, đang xem, đã chọn B' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Thoát' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('Tiến độ được lưu, bạn có thể tiếp tục sau.')).toBeInTheDocument();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Ở lại làm bài' }));
    expect(api.mock.calls.filter(([path]) => path === endpoint)).toHaveLength(0);
    fireEvent.click(screen.getByRole('button', { name: /câu 1/i }));
    fireEvent.click(screen.getByRole('button', { name: 'Thoát' }));
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Rời phòng thi' }));
    await waitFor(() => expect(api).toHaveBeenCalledWith(endpoint, expect.objectContaining({ keepalive: true })));
    expect(await screen.findByText('Dashboard')).toBeInTheDocument();
  });
});
