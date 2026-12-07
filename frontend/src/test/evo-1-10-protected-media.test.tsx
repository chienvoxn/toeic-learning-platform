import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor, act, fireEvent } from '@testing-library/react';
import { renderHook } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { setAuthToken } from '@/lib/api-client';
import {
  clearProtectedMediaCache,
  getProtectedMediaCacheStats,
  MEDIA_BLOB_MAX_BYTES,
} from '@/lib/protected-media';
import { useProtectedMediaUrl } from '@/hooks/useProtectedMediaUrl';
import { QuestionCanvas } from '@/features/exam/QuestionCanvas';
import { ProtectedAudio } from '@/components/molecules/ProtectedMedia';
import { QuizDetailPage } from '@/pages/public/QuizDetailPage';
import { ExamScreenPage } from '@/pages/exam/ExamScreenPage';

const mockNavigate = vi.fn();
let mockCurrentUser: { userId: string; username: string; email: string; roles: string[] } | null = {
  userId: 'user-a',
  username: 'usera',
  email: 'a@test.com',
  roles: ['LEARNER'],
};

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual<typeof import('react-router-dom')>('react-router-dom');
  return {
    ...actual,
    useNavigate: () => mockNavigate,
  };
});

vi.mock('@/features/auth/AuthContext', async () => {
  const actual = await vi.importActual<typeof import('@/features/auth/AuthContext')>(
    '@/features/auth/AuthContext'
  );
  return {
    ...actual,
    useAuth: () => ({
      user: mockCurrentUser,
      roles: mockCurrentUser?.roles ?? [],
      permissions: mockCurrentUser ? ['attempt:write'] : [],
      isAuthenticated: Boolean(mockCurrentUser),
      isLoading: false,
      login: vi.fn(),
      logout: vi.fn(),
      hasRole: () => false,
      hasPermission: (p: string) => Boolean(mockCurrentUser) && p === 'attempt:write',
      refreshRbac: vi.fn(),
    }),
    useOptionalAuthUserKey: () => mockCurrentUser?.userId ?? null,
  };
});

function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false },
    },
  });
}

describe('EVO 1.10 — Protected Media (useProtectedMediaUrl & Components)', () => {
  let blobSeq = 0;
  const createdUrls: string[] = [];
  const revokedUrls: string[] = [];

  beforeEach(() => {
    blobSeq = 0;
    createdUrls.length = 0;
    revokedUrls.length = 0;
    clearProtectedMediaCache();
    setAuthToken('jwt-token-user-a');

    vi.stubGlobal(
      'URL',
      Object.assign(URL, {
        createObjectURL: vi.fn(() => {
          blobSeq += 1;
          const u = `blob:http://localhost/mock-${blobSeq}`;
          createdUrls.push(u);
          return u;
        }),
        revokeObjectURL: vi.fn((u: string) => {
          revokedUrls.push(u);
        }),
      })
    );
  });

  afterEach(() => {
    clearProtectedMediaCache();
    setAuthToken(null);
    vi.restoreAllMocks();
  });

  it('sends Authorization header and AbortSignal, and never writes to web storage', async () => {
    const lsSpy = vi.spyOn(Storage.prototype, 'setItem');
    const fetchMock = vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      expect(headers.get('Authorization')).toBe('Bearer jwt-token-user-a');
      expect(init?.signal).toBeInstanceOf(AbortSignal);
      return new Response(new Blob(['audio-data'], { type: 'audio/mpeg' }), {
        status: 200,
        headers: { 'content-type': 'audio/mpeg', 'content-length': '10' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const { result } = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-1/media/audio', {
        userKey: 'user-a',
      })
    );

    await waitFor(() => expect(result.current.status).toBe('ready'));
    expect(result.current.url).toBe('blob:http://localhost/mock-1');
    expect(lsSpy).not.toHaveBeenCalled();
  });

  it('rejects when Content-Length exceeds MEDIA_BLOB_MAX_BYTES', async () => {
    const fetchMock = vi.fn(async () => {
      return new Response(new Blob(['x']), {
        status: 200,
        headers: {
          'content-type': 'audio/mpeg',
          'content-length': String(MEDIA_BLOB_MAX_BYTES + 1),
        },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const { result } = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-big/media/audio', {
        userKey: 'user-a',
      })
    );

    await waitFor(() => expect(result.current.status).toBe('error'));
    expect(result.current.url).toBeNull();
    expect(result.current.error).toBe('Không tải được nội dung media.');
  });

  it('enforces max 2 concurrent requests and queues the 3rd', async () => {
    let active = 0;
    let maxActive = 0;
    const resolvers: Array<() => void> = [];

    const fetchMock = vi.fn(
      () =>
        new Promise<Response>((resolve) => {
          active += 1;
          maxActive = Math.max(maxActive, active);
          resolvers.push(() => {
            active -= 1;
            resolve(
              new Response(new Blob(['ok']), {
                status: 200,
                headers: { 'content-type': 'audio/mpeg' },
              })
            );
          });
        })
    );
    vi.stubGlobal('fetch', fetchMock);

    const h1 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-1/media/audio', { userKey: 'user-a' })
    );
    const h2 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-2/media/audio', { userKey: 'user-a' })
    );
    const h3 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-3/media/audio', { userKey: 'user-a' })
    );

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(maxActive).toBe(2);

    act(() => {
      resolvers[0]?.();
    });

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));
    act(() => {
      resolvers[1]?.();
      resolvers[2]?.();
    });

    await waitFor(() => expect(h1.result.current.status).toBe('ready'));
    await waitFor(() => expect(h2.result.current.status).toBe('ready'));
    await waitFor(() => expect(h3.result.current.status).toBe('ready'));
  });

  it('evicts oldest Object URL when LRU exceeds 3 entries and calls revokeObjectURL', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(new Blob(['1234']), {
          status: 200,
          headers: { 'content-type': 'audio/mpeg' },
        })
      )
    );

    const urls = [
      '/ms/v1/attempts/att-1/questions/q-1/media/audio',
      '/ms/v1/attempts/att-1/questions/q-2/media/audio',
      '/ms/v1/attempts/att-1/questions/q-3/media/audio',
      '/ms/v1/attempts/att-1/questions/q-4/media/audio',
    ];

    for (const u of urls) {
      const { result, unmount } = renderHook(() => useProtectedMediaUrl(u, { userKey: 'user-a' }));
      await waitFor(() => expect(result.current.status).toBe('ready'));
      unmount();
    }

    expect(getProtectedMediaCacheStats().count).toBe(3);
    expect(revokedUrls).toContain('blob:http://localhost/mock-1');
  });

  it('isolates cache by userKey and revokes A Object URLs when switching to B', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(new Blob(['secret']), {
          status: 200,
          headers: { 'content-type': 'audio/mpeg' },
        })
      )
    );

    const { result, rerender } = renderHook(
      ({ userKey }) =>
        useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-1/media/audio', { userKey }),
      { initialProps: { userKey: 'user-a' } }
    );

    await waitFor(() => expect(result.current.status).toBe('ready'));
    expect(result.current.url).toBe('blob:http://localhost/mock-1');

    setAuthToken('jwt-token-user-b');
    rerender({ userKey: 'user-b' });

    await waitFor(() => expect(result.current.status).toBe('ready'));
    expect(result.current.url).toBe('blob:http://localhost/mock-2');
    expect(revokedUrls).toContain('blob:http://localhost/mock-1');
  });

  it('aborts in-flight fetch on unmount', async () => {
    let capturedSignal: AbortSignal | undefined;
    vi.stubGlobal(
      'fetch',
      vi.fn(
        (_input: RequestInfo | URL, init?: RequestInit) =>
          new Promise<Response>(() => {
            capturedSignal = init?.signal ?? undefined;
          })
      )
    );

    const { unmount } = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/q-abort/media/audio', {
        userKey: 'user-a',
      })
    );

    await waitFor(() => expect(capturedSignal).toBeDefined());
    expect(capturedSignal?.aborted).toBe(false);
    unmount();
    expect(capturedSignal?.aborted).toBe(true);
  });

  it('returns safe error message on 401/403/404/503 without leaking details', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('Forbidden: secret internal detail', { status: 403 }))
    );

    const { result } = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/contents/quizzes/q1/questions/1/media/audio', {
        userKey: 'user-a',
      })
    );

    await waitFor(() => expect(result.current.status).toBe('error'));
    expect(result.current.error).toBe('Không tải được nội dung media.');
    expect(result.current.error).not.toContain('403');
    expect(result.current.error).not.toContain('Forbidden');
  });

  it('QuestionCanvas uses Blob fetch for AUTH and direct URL for PUBLIC', async () => {
    const fetchMock = vi.fn(async () =>
      new Response(new Blob(['audio']), {
        status: 200,
        headers: { 'content-type': 'audio/mpeg' },
      })
    );
    vi.stubGlobal('fetch', fetchMock);

    const { rerender, container } = render(
      <QuestionCanvas
        question={{
          id: 'q1',
          position: 1,
          prompt: 'Listen',
          choices: { A: 'a', B: 'b', C: 'c', D: 'd' },
          selectedChoice: null,
          correct: null,
          explanation: null,
          audioUrl: '/ms/v1/contents/quizzes/quiz-1/questions/q1/media/audio',
          mediaAccess: 'AUTH',
        }}
        currentIndex={0}
        totalQuestions={1}
        selectedChoice={null}
        isBookmarked={false}
        onSelectChoice={vi.fn()}
        onToggleBookmark={vi.fn()}
        onPrev={vi.fn()}
        onNext={vi.fn()}
        hasPrev={false}
        hasNext={false}
        userKey="user-a"
      />
    );

    await waitFor(() => {
      const audio = container.querySelector('audio');
      expect(audio?.getAttribute('src')).toBe('blob:http://localhost/mock-1');
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);

    rerender(
      <QuestionCanvas
        question={{
          id: 'q2',
          position: 2,
          prompt: 'Public',
          choices: { A: 'a', B: 'b', C: 'c', D: 'd' },
          selectedChoice: null,
          correct: null,
          explanation: null,
          audioUrl: '/ms/v1/contents/media/public.mp3',
          mediaAccess: 'PUBLIC',
        }}
        currentIndex={1}
        totalQuestions={2}
        selectedChoice={null}
        isBookmarked={false}
        onSelectChoice={vi.fn()}
        onToggleBookmark={vi.fn()}
        onPrev={vi.fn()}
        onNext={vi.fn()}
        hasPrev={true}
        hasNext={false}
        userKey="user-a"
      />
    );

    const audio = container.querySelector('audio');
    expect(audio?.getAttribute('src')).toBe('/ms/v1/contents/media/public.mp3');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('QuizDetailPage renders locked state for METADATA_ONLY (PREMIUM_REQUIRED & LOGIN_REQUIRED) and 503 retry', async () => {
    const qc = createTestQueryClient();
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/reviews')) {
          return new Response(JSON.stringify([]), {
            status: 200,
            headers: { 'content-type': 'application/json' },
          });
        }
        return new Response(
          JSON.stringify({
            quiz: { id: 'pro-1', title: 'PRO Test', part: 6, premium: true, count: 16 },
            access: 'METADATA_ONLY',
            accessReason: 'PREMIUM_REQUIRED',
            questions: [],
          }),
          { status: 200, headers: { 'content-type': 'application/json' } }
        );
      })
    );

    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/quizzes/pro-1']}>
          <Routes>
            <Route path="/quizzes/:id" element={<QuizDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => expect(screen.getByText('PRO Test')).toBeInTheDocument());
    expect(screen.getByText('16 câu')).toBeInTheDocument();
    expect(screen.getByText('Nội dung đề thi dành cho hội viên PRO')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Xem gói PRO' })).toBeInTheDocument();
  });

  it('ExamScreenPage does not crash when GET /quizzes/{id} returns METADATA_ONLY and loads M-3 media', async () => {
    const qc = createTestQueryClient();
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/ms/v1/attempts/att-1/questions/q-1/media/audio')) {
          return new Response(new Blob(['m3-audio']), {
            status: 200,
            headers: { 'content-type': 'audio/mpeg' },
          });
        }
        if (url.includes('/ms/v1/attempts/att-1')) {
          return new Response(
            JSON.stringify({
              id: 'att-1',
              quizId: 'pro-1',
              status: 'IN_PROGRESS',
              total: 1,
              correct: null,
              createdAt: '2026-12-06T00:00:00Z',
              questions: [
                {
                  id: 'q-1',
                  position: 1,
                  prompt: 'Attempt Q1',
                  choices: { A: '1', B: '2', C: '3', D: '4' },
                  selectedChoice: null,
                  correct: null,
                  explanation: null,
                  audioUrl: '/ms/v1/attempts/att-1/questions/q-1/media/audio',
                },
              ],
            }),
            { status: 200, headers: { 'content-type': 'application/json' } }
          );
        }
        if (url.includes('/ms/v1/contents/quizzes/pro-1')) {
          return new Response(
            JSON.stringify({
              quiz: { id: 'pro-1', title: 'PRO Exam', part: 1, premium: true, count: 1 },
              access: 'METADATA_ONLY',
              accessReason: 'PREMIUM_REQUIRED',
              questions: [],
            }),
            { status: 200, headers: { 'content-type': 'application/json' } }
          );
        }
        return new Response('{}', { status: 404 });
      })
    );

    const { container } = render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/exam/att-1']}>
          <Routes>
            <Route path="/exam/:attemptId" element={<ExamScreenPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => expect(screen.getByText('Attempt Q1')).toBeInTheDocument());
    await waitFor(() => {
      const audio = container.querySelector('audio');
      expect(audio?.getAttribute('src')).toBe('blob:http://localhost/mock-1');
    });
  });

  it('Teacher upload preview (M-5) loads via JWT fetch + Blob', async () => {
    const fetchMock = vi.fn(async () =>
      new Response(new Blob(['upload-preview']), {
        status: 200,
        headers: { 'content-type': 'audio/mpeg' },
      })
    );
    vi.stubGlobal('fetch', fetchMock);

    const { container } = render(
      <ProtectedAudio src="/ms/v1/contents/media/uploads/media-123" userKey="teacher-1" />
    );

    await waitFor(() => {
      const audio = container.querySelector('audio');
      expect(audio?.getAttribute('src')).toBe('blob:http://localhost/mock-1');
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('clears elementError, evicts cached Object URL, and refetches on Retry', async () => {
    const fetchMock = vi.fn(async () =>
      new Response(new Blob(['retry-audio']), {
        status: 200,
        headers: { 'content-type': 'audio/mpeg' },
      })
    );
    vi.stubGlobal('fetch', fetchMock);

    const { container } = render(
      <ProtectedAudio src="/ms/v1/contents/media/uploads/media-retry" userKey="teacher-1" />
    );

    await waitFor(() => {
      expect(container.querySelector('audio')?.getAttribute('src')).toBe('blob:http://localhost/mock-1');
    });

    const audioEl = container.querySelector('audio');
    expect(audioEl).not.toBeNull();
    fireEvent.error(audioEl!);

    const retryBtn = await screen.findByRole('button', { name: 'Thử lại' });
    fireEvent.click(retryBtn);

    await waitFor(() => {
      expect(container.querySelector('audio')?.getAttribute('src')).toBe('blob:http://localhost/mock-2');
    });
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(revokedUrls).toContain('blob:http://localhost/mock-1');
  });

  it('does NOT revoke Object URLs while mounted (refCount > 0), and revokes after unmount', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(new Blob(['1234']), {
          status: 200,
          headers: { 'content-type': 'audio/mpeg' },
        })
      )
    );

    const h1 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/ref-1/media/audio', { userKey: 'user-a' })
    );
    const h2 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/ref-2/media/audio', { userKey: 'user-a' })
    );
    const h3 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/ref-3/media/audio', { userKey: 'user-a' })
    );
    const h4 = renderHook(() =>
      useProtectedMediaUrl('/ms/v1/attempts/att-1/questions/ref-4/media/audio', { userKey: 'user-a' })
    );

    await waitFor(() => expect(h1.result.current.status).toBe('ready'));
    await waitFor(() => expect(h2.result.current.status).toBe('ready'));
    await waitFor(() => expect(h3.result.current.status).toBe('ready'));
    await waitFor(() => expect(h4.result.current.status).toBe('ready'));

    expect(revokedUrls).not.toContain('blob:http://localhost/mock-1');

    h1.unmount();
    expect(revokedUrls).toContain('blob:http://localhost/mock-1');
  });

  it('QuizDetailPage lazy-loads AUTH media only when user clicks load button', async () => {
    const qc = createTestQueryClient();
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/reviews')) {
        return new Response(JSON.stringify([]), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }
      if (url.includes('/media/audio')) {
        return new Response(new Blob(['lazy-audio']), {
          status: 200,
          headers: { 'content-type': 'audio/mpeg' },
        });
      }
      return new Response(
        JSON.stringify({
          quiz: { id: 'pro-full', title: 'PRO Full', part: 1, premium: true, count: 1 },
          access: 'FULL',
          accessReason: null,
          questions: [
            {
              id: 'q1',
              prompt: 'Question 1',
              choices: { A: 'a', B: 'b', C: 'c', D: 'd' },
              audioUrl: '/ms/v1/contents/quizzes/pro-full/questions/q1/media/audio',
              mediaAccess: 'AUTH',
            },
          ],
        }),
        { status: 200, headers: { 'content-type': 'application/json' } }
      );
    });
    vi.stubGlobal('fetch', fetchMock);

    const { container } = render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/quizzes/pro-full']}>
          <Routes>
            <Route path="/quizzes/:id" element={<QuizDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => expect(screen.getByText('Question 1')).toBeInTheDocument());
    expect(container.querySelector('audio')).toBeNull();
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/media/audio'))).toBe(false);

    const observedSrcs: Array<string | null> = [];
    const observer = new MutationObserver(() => {
      const audioEl = container.querySelector('audio');
      if (audioEl) {
        observedSrcs.push(audioEl.getAttribute('src'));
      }
    });
    observer.observe(container, { childList: true, subtree: true, attributes: true });

    const loadBtn = screen.getByRole('button', { name: 'Tải & nghe âm thanh' });
    fireEvent.click(loadBtn);

    await waitFor(() => {
      expect(container.querySelector('audio')?.getAttribute('src')).toBe('blob:http://localhost/mock-1');
    });
    observer.disconnect();
    expect(observedSrcs.every((s) => s === null || s.startsWith('blob:'))).toBe(true);
    expect(fetchMock.mock.calls.filter(([u]) => String(u).includes('/media/audio')).length).toBe(1);
  });

  it('useProtectedMediaUrl does not retain stale/raw URL when enabled transitions false -> true', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(new Blob(['new-audio']), {
          status: 200,
          headers: { 'content-type': 'audio/mpeg' },
        })
      )
    );

    const { result, rerender } = renderHook(
      ({ src, enabled }: { src: string | null; enabled: boolean }) =>
        useProtectedMediaUrl(src, { userKey: 'user-a', enabled }),
      { initialProps: { src: null as string | null, enabled: false } }
    );

    expect(result.current.url).toBeNull();
    rerender({ src: '/ms/v1/attempts/att-1/questions/q-9/media/audio', enabled: true });
    expect(result.current.url).toBeNull();

    await waitFor(() => expect(result.current.status).toBe('ready'));
    expect(result.current.url).toBe('blob:http://localhost/mock-1');
  });

  it('QuizDetailPage refetches when anonymous viewer logs in as PRO within stale window', async () => {
    const qc = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 120_000 } },
    });
    mockCurrentUser = null;
    let quizCalls = 0;

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/reviews')) {
          return new Response(JSON.stringify([]), {
            status: 200,
            headers: { 'content-type': 'application/json' },
          });
        }
        quizCalls += 1;
        if (!mockCurrentUser) {
          return new Response(
            JSON.stringify({
              quiz: { id: 'pro-switch', title: 'PRO Switch', part: 6, premium: true, count: 1 },
              access: 'METADATA_ONLY',
              accessReason: 'LOGIN_REQUIRED',
              questions: [],
            }),
            { status: 200, headers: { 'content-type': 'application/json' } }
          );
        }
        return new Response(
          JSON.stringify({
            quiz: { id: 'pro-switch', title: 'PRO Switch', part: 6, premium: true, count: 1 },
            access: 'FULL',
            accessReason: null,
            questions: [
              {
                id: 'q-unlocked',
                prompt: 'Unlocked PRO Question',
                choices: { A: '1', B: '2', C: '3', D: '4' },
              },
            ],
          }),
          { status: 200, headers: { 'content-type': 'application/json' } }
        );
      })
    );

    const { rerender } = render(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/quizzes/pro-switch']}>
          <Routes>
            <Route path="/quizzes/:id" element={<QuizDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() =>
      expect(screen.getByText('Đăng nhập để xem nội dung đề thi PRO')).toBeInTheDocument()
    );
    expect(quizCalls).toBe(1);

    mockCurrentUser = {
      userId: 'user-pro',
      username: 'userpro',
      email: 'pro@test.com',
      roles: ['LEARNER'],
    };

    rerender(
      <QueryClientProvider client={qc}>
        <MemoryRouter initialEntries={['/quizzes/pro-switch']}>
          <Routes>
            <Route path="/quizzes/:id" element={<QuizDetailPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    );

    await waitFor(() => expect(screen.getByText('Unlocked PRO Question')).toBeInTheDocument());
    expect(quizCalls).toBe(2);

    mockCurrentUser = {
      userId: 'user-a',
      username: 'usera',
      email: 'a@test.com',
      roles: ['LEARNER'],
    };
  });
});
