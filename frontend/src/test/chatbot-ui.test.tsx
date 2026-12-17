import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { SafeMarkdown } from '@/features/chat/SafeMarkdown';
import { formatChatWarning } from '@/features/chat/chatWarnings';
import {
  ChatbotApiError,
  getChatCapabilities,
  sendChatMessage,
} from '@/api/chatbot';
import { LearnerLayout } from '@/layouts/LearnerLayout';

const auth = vi.hoisted(() => ({ learner: true }));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'u1', email: 'learner@test.com', displayName: 'Learner' },
    logout: vi.fn(),
    hasRole: (r: string) => r === 'LEARNER' && auth.learner,
  }),
}));

function LearnerTestPage() {
  return (
    <>
      <p>{useLocation().pathname}</p>
      <Link to="/learner/history">Mở trang lịch sử</Link>
      <Link to="/exam/attempt">Làm bài thi</Link>
    </>
  );
}

function renderLearner(initialEntry = '/learner/chat') {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/learner" element={<LearnerLayout />}>
            <Route path="chat" element={<></>} />
            <Route path="dashboard" element={<LearnerTestPage />} />
            <Route path="history" element={<LearnerTestPage />} />
          </Route>
          <Route path="/exam/:attemptId" element={<div>Bài thi</div>} />
          <Route path="/teacher/dashboard" element={<div>Giảng viên</div>} />
          <Route path="/admin/dashboard" element={<div>Quản trị</div>} />
          <Route path="/" element={<div>Trang chủ</div>} />
          <Route path="/login" element={<div>Login Page</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('Chatbot UI & SafeMarkdown (T5: UI-01..UI-12)', () => {
  const originalFetch = global.fetch;

  beforeEach(() => {
    window.localStorage.clear();
    window.sessionStorage.clear();
    auth.learner = true;
  });

  afterEach(() => {
    global.fetch = originalFetch;
    vi.restoreAllMocks();
  });

  it('opens from the launcher, focuses the composer, and closes with Escape or the close button', async () => {
    global.fetch = vi.fn(async () => Response.json({ items: [] }));
    renderLearner('/learner/dashboard');
    const launcher = screen.getByRole('button', { name: 'Mở trợ lý TOEIC' });
    expect(screen.queryByRole('dialog')).toBeNull();
    fireEvent.click(launcher);
    const input = await screen.findByRole('textbox');
    expect(input).toHaveFocus();
    expect(input).toHaveAttribute('maxlength', '1000');
    expect(screen.getByRole('dialog', { name: 'Trợ lý TOEIC' })).toBeVisible();
    fireEvent.keyDown(input, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(launcher).toHaveFocus();
    fireEvent.click(launcher);
    fireEvent.click(screen.getByRole('button', { name: 'Đóng trợ lý TOEIC' }));
    expect(launcher).toHaveFocus();
  });

  it('opens from the sidebar without navigating and keeps the draft and log across Learner routes', async () => {
    global.fetch = vi.fn(async () => Response.json({ items: [] }));
    renderLearner('/learner/dashboard');
    fireEvent.click(screen.getByRole('button', { name: 'Trợ lý TOEIC' }));
    const input = await screen.findByRole('textbox');
    expect(screen.getByText('/learner/dashboard')).toBeVisible();
    fireEvent.change(input, { target: { value: 'Bản nháp' } });
    const log = screen.getByRole('log');
    log.scrollTop = 40;
    fireEvent.click(screen.getByRole('link', { name: 'Mở trang lịch sử' }));
    expect(screen.getByText('/learner/history')).toBeVisible();
    expect(screen.getByRole('textbox')).toBe(input);
    expect(input).toHaveValue('Bản nháp');
    expect(screen.getByRole('log').scrollTop).toBe(40);
    fireEvent.click(screen.getByRole('link', { name: 'Làm bài thi' }));
    expect(screen.getByText('Bài thi')).toBeVisible();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Mở trợ lý TOEIC' })).toBeNull();
  });

  it('redirects legacy links to the dashboard and remembers open and closed states across mounts', async () => {
    global.fetch = vi.fn(async () => Response.json({ items: [] }));
    const legacy = renderLearner();
    expect(await screen.findByText('/learner/dashboard')).toBeVisible();
    await screen.findByRole('textbox');
    legacy.unmount();
    const reopened = renderLearner('/learner/history');
    await screen.findByRole('textbox');
    fireEvent.click(screen.getByRole('button', { name: 'Đóng trợ lý TOEIC' }));
    reopened.unmount();
    renderLearner('/learner/dashboard');
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it.each(['/', '/teacher/dashboard', '/admin/dashboard'])('hides the launcher on %s', path => {
    renderLearner(path);
    expect(screen.queryByRole('button', { name: 'Mở trợ lý TOEIC' })).toBeNull();
  });

  it('hides the launcher from users without the Learner role', () => {
    auth.learner = false;
    global.fetch = vi.fn(async () => Response.json({}));
    renderLearner('/learner/dashboard');
    expect(screen.queryByRole('button', { name: 'Mở trợ lý TOEIC' })).toBeNull();
  });

  it('UI-05: renders <script> and <img onerror> strictly as safe text without executing HTML', () => {
    const malicious =
      '**Từ vựng:** <script>window.__xss=1</script> và <img src=x onerror="alert(1)">';
    const { container } = render(
      <MemoryRouter>
        <SafeMarkdown content={malicious} />
      </MemoryRouter>
    );

    expect(container.querySelector('script')).toBeNull();
    expect(container.querySelector('img')).toBeNull();
    expect(container.textContent).toContain('<script>window.__xss=1</script>');
    expect(container.textContent).toContain('<img src=x onerror="alert(1)">');
  });

  it('maps warnings to friendly Vietnamese labels', () => {
    expect(formatChatWarning('LEARNER_ONLY')).toBe(
      'Tra từ trong kho hiện chỉ dành cho tài khoản học viên'
    );
    expect(formatChatWarning('SOURCE_UNAVAILABLE')).toContain('tạm gián đoạn');
    expect(formatChatWarning('FEATURE_DISABLED')).toContain('tạm tắt');
  });

  it('API client parses error codes and Retry-After header on 429', async () => {
    global.fetch = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          code: 'RATE_LIMITED',
          message: 'Too many requests',
          requestId: 'req-429',
        }),
        {
          status: 429,
          headers: {
            'Content-Type': 'application/json',
            'Retry-After': '17',
          },
        }
      )
    );

    await expect(
      sendChatMessage('conv-1', {
        clientMessageId: '11111111-1111-4111-8111-111111111111',
        message: 'Mẹo Part 5',
      })
    ).rejects.toMatchObject({
      name: 'ChatbotApiError',
      status: 429,
      code: 'RATE_LIMITED',
      retryAfterSeconds: 17,
      requestId: 'req-429',
    } satisfies Partial<ChatbotApiError>);
  });

  it('UI-10 & UI-03: shows only enabled feature chips and displays no quota bar', async () => {
    global.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/capabilities')) {
        return new Response(
          JSON.stringify({
            vocabulary: true,
            tips: false,
            practice: false,
            llmMode: 'fake',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (url.includes('/conversations')) {
        return new Response(
          JSON.stringify({ items: [], nextCursor: null }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('{}', { status: 200 });
    }) as unknown as typeof fetch;

    renderLearner();

    await waitFor(() => {
      expect(
        screen.getByRole('button', { name: 'negotiate nghĩa là gì?' })
      ).toBeInTheDocument();
    });
    expect(
      screen.queryByRole('button', { name: /Mẹo làm Part 5/i })
    ).toBeNull();
    expect(
      screen.queryByRole('button', { name: /Có đề Part 3/i })
    ).toBeNull();
    expect(screen.queryByText(/lượt còn lại/i)).toBeNull();
  });

  it.each([
    ['gemini', /^Câu hỏi và tối đa 4 tin nhắn gần nhất được gửi tới Google Gemini/],
    ['fake', /^Chế độ thử nghiệm \(không gửi nội dung chat ra ngoài\)/],
    [undefined, /^Khi dùng Gemini, câu hỏi và tối đa 4 tin nhắn gần nhất/],
  ] as const)('describes chat privacy when llmMode is %s', async (llmMode, notice) => {
    global.fetch = vi.fn(async (input: RequestInfo | URL) => {
      return String(input).endsWith('/capabilities')
        ? Response.json({ vocabulary: true, tips: false, practice: false, llmMode })
        : Response.json({ items: [], nextCursor: null });
    });

    renderLearner();

    await screen.findByRole('button', { name: 'negotiate nghĩa là gì?' });
    expect(screen.getByRole('status')).toHaveTextContent(notice);
    expect(screen.getByRole('textbox')).toHaveAccessibleDescription(notice);
  });

  it('UI-06: displays service paused banner on 502/503', async () => {
    global.fetch = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          code: 'DEPENDENCY_UNAVAILABLE',
          message: 'Bad gateway',
        }),
        { status: 503, headers: { 'Content-Type': 'application/json' } }
      )
    );

    renderLearner();

    await waitFor(() => {
      expect(
        screen.getByText('Trợ lý đang tạm ngưng, vui lòng quay lại sau')
      ).toBeInTheDocument();
    });
  });

  it('UI-07, UI-04 & UI-12: retries failed network send with identical clientMessageId, links deck chip, and never writes chat to localStorage', async () => {
    const sentClientIds: string[] = [];
    let failFirstSend = true;
    const convId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
    const deckId = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd';
    const cardId = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc';
    let storedMessages: unknown[] = [];

    global.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method || 'GET';

      if (url.includes('/capabilities')) {
        return new Response(
          JSON.stringify({
            vocabulary: true,
            tips: true,
            practice: true,
            llmMode: 'fake',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (url.endsWith('/conversations') && method === 'POST') {
        return new Response(
          JSON.stringify({
            id: convId,
            title: 'considerable nghĩa là gì?',
            createdAt: '2026-12-17T07:00:00Z',
            updatedAt: '2026-12-17T07:00:00Z',
          }),
          { status: 201, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (url.includes('/conversations?') && method === 'GET') {
        return new Response(
          JSON.stringify({
            items: [
              {
                id: convId,
                title: 'considerable nghĩa là gì?',
                createdAt: '2026-12-17T07:00:00Z',
                updatedAt: '2026-12-17T07:00:00Z',
              },
            ],
            nextCursor: null,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (url.includes(`/conversations/${convId}/messages`) && method === 'POST') {
        const parsed = JSON.parse(String(init?.body || '{}'));
        sentClientIds.push(parsed.clientMessageId);
        if (failFirstSend) {
          failFirstSend = false;
          throw new TypeError('Failed to fetch');
        }
        storedMessages = [
          {
            id: 'm1',
            turnId: 't1',
            role: 'USER',
            content: parsed.message,
            sources: [],
            warnings: [],
            createdAt: '2026-12-17T07:00:01Z',
          },
          {
            id: 'm2',
            turnId: 't1',
            role: 'ASSISTANT',
            content: '**considerable**: đáng kể',
            status: 'ANSWERED',
            intent: 'VOCABULARY',
            sources: [
              {
                type: 'VOCABULARY',
                refId: cardId,
                deckId,
                label: 'considerable',
              },
            ],
            warnings: [],
            createdAt: '2026-12-17T07:00:02Z',
          },
        ];
        return new Response(
          JSON.stringify({
            turnId: 't1',
            messageId: 'm2',
            status: 'ANSWERED',
            intent: 'VOCABULARY',
            answer: '**considerable**: đáng kể',
            sources: [
              {
                type: 'VOCABULARY',
                refId: cardId,
                deckId,
                label: 'considerable',
              },
            ],
            warnings: [],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (url.includes(`/conversations/${convId}/messages`) && method === 'GET') {
        return new Response(
          JSON.stringify({ items: storedMessages, nextCursor: null }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('{}', { status: 200 });
    }) as unknown as typeof fetch;

    renderLearner(`/learner/chat?c=${convId}`);

    const input = await screen.findByLabelText('Nhập câu hỏi cho Trợ lý TOEIC');
    fireEvent.change(input, { target: { value: 'considerable nghĩa là gì?' } });
    fireEvent.click(screen.getByRole('button', { name: 'Gửi tin nhắn' }));

    // Failed draft appears with Retry button
    const retryBtn = await screen.findByRole('button', { name: /Thử lại/i });
    expect(sentClientIds.length).toBe(1);

    // Clicking Retry reuses the EXACT same clientMessageId!
    fireEvent.click(retryBtn);

    const deckLink = await screen.findByRole('link', {
      name: /Từ vựng: considerable/i,
    });
    expect(sentClientIds.length).toBe(2);
    expect(sentClientIds[1]).toBe(sentClientIds[0]);
    expect(deckLink.getAttribute('href')).toBe(
      `/learner/vocabulary/decks/${deckId}`
    );
    expect(window.localStorage.length).toBe(0);

    // Ensure getChatCapabilities export works cleanly
    const caps = await getChatCapabilities();
    expect(caps.vocabulary).toBe(true);
  });
});
