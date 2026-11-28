import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import { AttemptView } from '@/types/attempt';
import { QuizView } from '@/types/quiz';
import { ExamResultDetailPage } from '@/pages/learner/ExamResultDetailPage';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => 'mock-jwt-token',
  setAuthToken: vi.fn(),
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'learner-1',
      email: 'learner@toeic.vn',
      displayName: 'Test Learner',
      role: 'LEARNER',
      roles: ['LEARNER'],
    },
    roles: ['LEARNER'],
    permissions: ['assessment:submit'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: (r: string) => r === 'LEARNER',
    hasPermission: () => true,
    logout: vi.fn(),
  }),
}));

function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
}

const baseQuiz: QuizView = {
  id: 'quiz-p5',
  title: 'TOEIC Grammar & Part 2 Review',
  part: 5,
  premium: false,
  count: 3,
};

function renderResultPage(attemptId: string) {
  const client = createTestQueryClient();
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[`/learner/results/${attemptId}`]}>
        <Routes>
          <Route path="/learner/results/:attemptId" element={<ExamResultDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('Wave 8D+ DEP-01 Result Contract Regression Suite', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('displays distinct labels and semantic styles for correct, wrong, and unanswered graded questions', async () => {
    const attempt: AttemptView = {
      id: 'att-graded-1',
      quizId: 'quiz-p5',
      status: 'GRADED',
      total: 3,
      correct: 1,
      createdAt: '2026-11-28T16:00:00Z',
      questions: [
        {
          id: 'q-correct',
          position: 1,
          prompt: 'Q1 Correct Answer Prompt',
          choices: { A: 'Correct Alpha', B: 'Opt Beta', C: 'Opt Gamma', D: 'Opt Delta' },
          selectedChoice: 'A',
          correct: true,
          correctChoice: 'A',
          explanation: 'Exp 1: Alpha is correct.',
        },
        {
          id: 'q-wrong',
          position: 2,
          prompt: 'Q2 Wrong Answer Prompt',
          choices: { A: 'Right Answer A', B: 'Wrong Pick B', C: 'Opt C2', D: 'Opt D2' },
          selectedChoice: 'B',
          correct: false,
          correctChoice: 'A',
          explanation: 'Exp 2: A is right, not B.',
        },
        {
          id: 'q-unanswered',
          position: 3,
          prompt: 'Q3 Unanswered Prompt',
          choices: { A: 'Opt A3', B: 'Opt B3', C: 'Right Answer C', D: 'Opt D3' },
          selectedChoice: null,
          correct: false,
          correctChoice: 'C',
          explanation: 'Exp 3: C is the right answer.',
        },
      ],
    };

    mockedApiRequest.mockImplementation(async (path) => {
      if (path === '/ms/v1/attempts/att-graded-1') return attempt;
      if (path === '/ms/v1/contents/quizzes') return [baseQuiz];
      throw new Error(`Unexpected path: ${path}`);
    });

    renderResultPage('att-graded-1');

    expect(await screen.findByText('Q1 Correct Answer Prompt')).toBeInTheDocument();

    // 1. Correct selected answer shows unified "Bạn đã chọn · Đáp án đúng" without duplicate "Đáp án đúng" pill
    expect(screen.getByText('Bạn đã chọn · Đáp án đúng')).toBeInTheDocument();
    const q1CorrectCard = screen.getByText('Correct Alpha').closest('div.rounded-md');
    expect(q1CorrectCard).toHaveClass('bg-success/45');

    // 2. Wrong selected answer shows "Bạn đã chọn" with error style on B and "Đáp án đúng" with success style on A
    expect(screen.getByText('Bạn đã chọn')).toBeInTheDocument();
    const q2WrongCard = screen.getByText('Wrong Pick B').closest('div.rounded-md');
    expect(q2WrongCard).toHaveClass('bg-destructive/40');
    const q2RightCard = screen.getByText('Right Answer A').closest('div.rounded-md');
    expect(q2RightCard).toHaveClass('bg-success/45');

    // 3. Unanswered question still highlights C with "Đáp án đúng" and success style
    const q3RightCard = screen.getByText('Right Answer C').closest('div.rounded-md');
    expect(q3RightCard).toHaveClass('bg-success/45');
    expect(screen.getAllByText('Đáp án đúng')).toHaveLength(2);

    // Explanations preserved
    expect(screen.getByText('Exp 1: Alpha is correct.')).toBeInTheDocument();
    expect(screen.getByText('Exp 2: A is right, not B.')).toBeInTheDocument();
    expect(screen.getByText('Exp 3: C is the right answer.')).toBeInTheDocument();

    // Result filter tabs and counts remain accurate
    fireEvent.click(screen.getByText(/Trả lời sai \(1\)/i));
    expect(screen.getByText('Q2 Wrong Answer Prompt')).toBeInTheDocument();
    expect(screen.queryByText('Q1 Correct Answer Prompt')).not.toBeInTheDocument();
    expect(screen.queryByText('Q3 Unanswered Prompt')).not.toBeInTheDocument();

    fireEvent.click(screen.getByText(/Bỏ trống \(1\)/i));
    expect(screen.getByText('Q3 Unanswered Prompt')).toBeInTheDocument();
    expect(screen.queryByText('Q2 Wrong Answer Prompt')).not.toBeInTheDocument();
  });

  it('preserves truthful legacy fallback when correctChoice is missing, null, or invalid', async () => {
    const attempt: AttemptView = {
      id: 'att-legacy-1',
      quizId: 'quiz-p5',
      status: 'GRADED',
      total: 3,
      correct: 1,
      createdAt: '2026-11-28T16:00:00Z',
      questions: [
        {
          id: 'q-missing',
          position: 1,
          prompt: 'Q1 Legacy Missing Key',
          choices: { A: 'Opt A1', B: 'Opt B1', C: 'Opt C1', D: 'Opt D1' },
          selectedChoice: 'A',
          correct: true,
          explanation: 'Exp legacy 1',
        },
        {
          id: 'q-null',
          position: 2,
          prompt: 'Q2 Null Key',
          choices: { A: 'Opt A2', B: 'Opt B2', C: 'Opt C2', D: 'Opt D2' },
          selectedChoice: 'B',
          correct: false,
          correctChoice: null,
          explanation: 'Exp legacy 2',
        },
        {
          id: 'q-invalid',
          position: 3,
          prompt: 'Q3 Invalid Key Z',
          choices: { A: 'Opt A3', B: 'Opt B3', C: 'Opt C3' },
          selectedChoice: null,
          correct: false,
          correctChoice: 'Z',
          explanation: 'Exp invalid key',
        },
      ],
    };

    mockedApiRequest.mockImplementation(async (path) => {
      if (path === '/ms/v1/attempts/att-legacy-1') return attempt;
      if (path === '/ms/v1/contents/quizzes') return [baseQuiz];
      throw new Error(`Unexpected path: ${path}`);
    });

    renderResultPage('att-legacy-1');

    expect(await screen.findByText('Q1 Legacy Missing Key')).toBeInTheDocument();
    expect(screen.getByText('Bạn chọn · Đúng')).toBeInTheDocument();
    expect(screen.getByText('Bạn chọn · Sai')).toBeInTheDocument();
    expect(screen.queryByText('Đáp án đúng')).not.toBeInTheDocument();
    expect(screen.queryByText('Bạn đã chọn · Đáp án đúng')).not.toBeInTheDocument();
  });

  it('never reveals answer key on IN_PROGRESS attempt even if fixture unexpectedly includes correctChoice', async () => {
    const inProgressAttempt: AttemptView = {
      id: 'att-prog-1',
      quizId: 'quiz-p5',
      status: 'IN_PROGRESS',
      total: 1,
      correct: null,
      createdAt: '2026-11-28T16:00:00Z',
      questions: [
        {
          id: 'q-prog',
          position: 1,
          prompt: 'Q1 In Progress Prompt',
          choices: { A: 'Opt A', B: 'Opt B', C: 'Opt C', D: 'Opt D' },
          selectedChoice: 'A',
          correct: null,
          correctChoice: 'B',
          explanation: 'Should not show',
        },
      ],
    };

    mockedApiRequest.mockImplementation(async (path) => {
      if (path === '/ms/v1/attempts/att-prog-1') return inProgressAttempt;
      if (path === '/ms/v1/contents/quizzes') return [baseQuiz];
      throw new Error(`Unexpected path: ${path}`);
    });

    renderResultPage('att-prog-1');

    expect(await screen.findByText('Q1 In Progress Prompt')).toBeInTheDocument();
    expect(screen.getByText('Bài thi chưa được nộp')).toBeInTheDocument();
    expect(screen.getByText('Bạn chọn')).toBeInTheDocument();
    expect(screen.queryByText('Đáp án đúng')).not.toBeInTheDocument();
    expect(screen.queryByText('Should not show')).not.toBeInTheDocument();
    const optB = screen.getByText('Opt B').closest('div.rounded-md');
    expect(optB).not.toHaveClass('bg-success/45');
  });

  it('supports Part 2 A-C questions with valid A-C correctChoice without synthesizing D', async () => {
    const part2Attempt: AttemptView = {
      id: 'att-part2-1',
      quizId: 'quiz-part2',
      status: 'GRADED',
      total: 1,
      correct: 0,
      createdAt: '2026-11-28T16:00:00Z',
      questions: [
        {
          id: 'q-p2',
          position: 1,
          prompt: 'Where is the meeting room?',
          choices: { A: 'On the second floor.', B: 'At 3 PM.', C: 'Yes, I did.' },
          selectedChoice: 'B',
          correct: false,
          correctChoice: 'A',
          explanation: 'Where questions expect a location.',
        },
      ],
    };

    mockedApiRequest.mockImplementation(async (path) => {
      if (path === '/ms/v1/attempts/att-part2-1') return part2Attempt;
      if (path === '/ms/v1/contents/quizzes') {
        return [{ id: 'quiz-part2', title: 'Part 2 Audio Drill', part: 2, premium: false, count: 1 }];
      }
      throw new Error(`Unexpected path: ${path}`);
    });

    renderResultPage('att-part2-1');

    expect(await screen.findByText('Where is the meeting room?')).toBeInTheDocument();
    expect(screen.getByText('Đáp án đúng')).toBeInTheDocument();
    expect(screen.getByText('Bạn đã chọn')).toBeInTheDocument();
    expect(screen.queryByText(/^D$/)).not.toBeInTheDocument();
  });
});
