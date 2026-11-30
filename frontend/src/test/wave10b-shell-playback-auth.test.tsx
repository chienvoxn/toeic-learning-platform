import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor, act } from '@testing-library/react';
import { AuthProvider, useAuth } from '@/features/auth/AuthContext';
import { PlaybackSessionManager, playbackRegistry } from '@/features/listening/playbackSession';
import { apiRequest, getAuthToken, setAuthToken } from '@/lib/api-client';
import { clearMediaPlayback } from '@/api/listening';
import { ApiError } from '@/types/api';
import { UserView, RbacAccess } from '@/types/auth';

vi.mock('@/lib/api-client', async () => {
  const actual = await vi.importActual<typeof import('@/lib/api-client')>('@/lib/api-client');
  return {
    ...actual,
    apiRequest: vi.fn(),
  };
});

describe('Wave 10B-3: PlaybackSessionManager (AT-P21, AT-P22, AT-P23)', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-01T00:00:00.000Z'));
    localStorage.clear();
    sessionStorage.clear();
    setAuthToken('jwt-learner-a');
  });

  afterEach(async () => {
    await playbackRegistry.stopAll();
    vi.useRealTimers();
    setAuthToken(null);
    localStorage.clear();
    sessionStorage.clear();
  });

  it('AT-P21: renews exactly once at renewAfter and does NOT emit url change when url is unchanged', async () => {
    const manager = new PlaybackSessionManager();
    const onUrlChange = vi.fn();
    const fetchPlayback = vi
      .fn()
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD' as const,
        stream: {
          url: '/ms/v1/contents/listening/media/m-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:05:00.000Z',
          renewAfter: '2026-12-01T00:04:00.000Z',
        },
      })
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD' as const,
        stream: {
          url: '/ms/v1/contents/listening/media/m-1/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:09:00.000Z',
          renewAfter: '2026-12-01T00:08:00.000Z',
        },
      });

    await manager.start({
      mediaId: 'm-1',
      lessonId: 'l-1',
      fetchPlayback,
      onUrlChange,
    });

    expect(fetchPlayback).toHaveBeenCalledTimes(1);
    expect(onUrlChange).toHaveBeenCalledTimes(1);

    // Advance just before renewAfter (240s)
    await vi.advanceTimersByTimeAsync(239_000);
    expect(fetchPlayback).toHaveBeenCalledTimes(1);

    // Advance to renewAfter
    await vi.advanceTimersByTimeAsync(1_000);
    expect(fetchPlayback).toHaveBeenCalledTimes(2);
    // URL is identical -> onUrlChange must NOT fire again (no src reset)
    expect(onUrlChange).toHaveBeenCalledTimes(1);

    // Confirm no sensitive playback URL or cookie written to storage
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.getItem('lmt_m1')).toBeNull();

    await manager.stopAll();
  });

  it('AT-P22: recover refreshes playback via API and returns preserved seek position', async () => {
    const manager = new PlaybackSessionManager();
    const fetchPlayback = vi
      .fn()
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD' as const,
        stream: {
          url: '/ms/v1/contents/listening/media/m-2/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:05:00.000Z',
          renewAfter: '2026-12-01T00:04:00.000Z',
        },
      })
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD' as const,
        stream: {
          url: '/ms/v1/contents/listening/media/m-2/stream?v=2',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:10:00.000Z',
          renewAfter: '2026-12-01T00:09:00.000Z',
        },
      });

    await manager.start({ mediaId: 'm-2', fetchPlayback });

    const recoverPromise = manager.recover('m-2', {
      getCurrentTime: () => 87.5,
    });
    await vi.advanceTimersByTimeAsync(1000);
    const result = await recoverPromise;

    expect(result).toEqual({
      recovered: true,
      status: 'ACTIVE',
      url: '/ms/v1/contents/listening/media/m-2/stream?v=2',
      urlChanged: true,
      seekToSeconds: 87.5,
    });

    await manager.stopAll();
  });

  it('AT-P23: treats 404/403/410 as terminal UNAVAILABLE/FORBIDDEN without retrying', async () => {
    for (const testCase of [
      { status: 410, code: 'LESSON_UNAVAILABLE', expected: 'UNAVAILABLE' },
      { status: 404, code: 'NOT_FOUND', expected: 'UNAVAILABLE' },
      { status: 403, code: 'FORBIDDEN', expected: 'FORBIDDEN' },
    ] as const) {
      const manager = new PlaybackSessionManager();
      const onTerminalError = vi.fn();
      const fetchPlayback = vi
        .fn()
        .mockResolvedValueOnce({
          sourceType: 'UPLOAD' as const,
          stream: {
            url: '/ms/v1/contents/listening/media/m-term/stream',
            credential: 'COOKIE',
            expiresAt: '2026-12-01T00:05:00.000Z',
            renewAfter: '2026-12-01T00:04:00.000Z',
          },
        })
        .mockRejectedValueOnce(
          new ApiError(testCase.status, 'Terminal', { code: testCase.code, details: null })
        );

      await manager.start({ mediaId: 'm-term', fetchPlayback, onTerminalError });

      const recoverPromise = manager.recover('m-term', { getCurrentTime: () => 15 });
      await vi.advanceTimersByTimeAsync(1000);
      const res = await recoverPromise;

      expect(res).toMatchObject({ recovered: false, status: testCase.expected });
      expect(fetchPlayback).toHaveBeenCalledTimes(2);
      expect(onTerminalError).toHaveBeenCalledWith(testCase.expected, expect.any(ApiError));

      // Calling recover again does NOT retry
      const second = await manager.recover('m-term', { getCurrentTime: () => 15 });
      expect(second).toMatchObject({ recovered: false, status: testCase.expected });
      expect(fetchPlayback).toHaveBeenCalledTimes(2);

      await manager.stopAll();
    }
  });

  it('enforces max 3 recovery attempts in 60 seconds with 1s, 2s, 4s backoff then transitions to RETRY_EXHAUSTED', async () => {
    const manager = new PlaybackSessionManager();
    const fetchPlayback = vi
      .fn()
      .mockResolvedValueOnce({
        sourceType: 'UPLOAD' as const,
        stream: {
          url: '/ms/v1/contents/listening/media/m-retry/stream',
          credential: 'COOKIE',
          expiresAt: '2026-12-01T00:05:00.000Z',
          renewAfter: '2026-12-01T00:04:00.000Z',
        },
      })
      .mockRejectedValue(new ApiError(503, 'Service Unavailable'));

    await manager.start({ mediaId: 'm-retry', fetchPlayback });

    const recoverPromise = manager.recover('m-retry', { getCurrentTime: () => 10 });

    // 1s -> attempt 1, 2s -> attempt 2, 4s -> attempt 3 -> exhausted
    await vi.advanceTimersByTimeAsync(1000);
    expect(fetchPlayback).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchPlayback).toHaveBeenCalledTimes(3);
    await vi.advanceTimersByTimeAsync(4000);
    expect(fetchPlayback).toHaveBeenCalledTimes(4);

    const res = await recoverPromise;
    expect(res).toMatchObject({ recovered: false, status: 'RETRY_EXHAUSTED' });
    expect(manager.getSession('m-retry')?.status).toBe('RETRY_EXHAUSTED');

    // Subsequent automatic recover does not hit API
    const blocked = await manager.recover('m-retry', { getCurrentTime: () => 10 });
    expect(blocked).toMatchObject({ recovered: false, status: 'RETRY_EXHAUSTED' });
    expect(fetchPlayback).toHaveBeenCalledTimes(4);

    await manager.stopAll();
  });

  it('stop cancels timers and calls DELETE playback; stopAll stops every session with Promise.allSettled', async () => {
    const manager = new PlaybackSessionManager();
    const fetchA = vi.fn().mockResolvedValue({
      sourceType: 'UPLOAD' as const,
      stream: {
        url: '/ms/v1/contents/listening/media/m-a/stream',
        credential: 'COOKIE',
        expiresAt: '2026-12-01T00:05:00.000Z',
        renewAfter: '2026-12-01T00:04:00.000Z',
      },
    });
    const fetchB = vi.fn().mockImplementation(async () => ({
      sourceType: 'UPLOAD' as const,
      stream: {
        url: '/ms/v1/contents/listening/media/m-b/stream',
        credential: 'COOKIE',
        expiresAt: new Date(Date.now() + 300_000).toISOString(),
        renewAfter: new Date(Date.now() + 240_000).toISOString(),
      },
    }));

    mockedApiRequest.mockImplementation(async (url, init) => {
      if (url.endsWith('/m-a/playback') && init?.method === 'DELETE') {
        throw new Error('Network error swallowed by stop');
      }
      return {} as never;
    });

    await manager.start({ mediaId: 'm-a', fetchPlayback: fetchA });
    await manager.start({ mediaId: 'm-b', fetchPlayback: fetchB });
    expect(manager.hasActive()).toBe(true);

    await manager.stop('m-a');
    expect(mockedApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/media/m-a/playback',
      { method: 'DELETE' }
    );
    expect(manager.getSession('m-a')).toBeUndefined();

    // Advancing past renewAfter must NOT call fetchA
    await vi.advanceTimersByTimeAsync(250_000);
    expect(fetchA).toHaveBeenCalledTimes(1);
    expect(fetchB).toHaveBeenCalledTimes(2);

    await manager.stopAll();
    expect(mockedApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/media/m-b/playback',
      { method: 'DELETE' }
    );
    expect(manager.hasActive()).toBe(false);
  });

  it('AuthContext logout and account switch call DELETE playback BEFORE clearing JWT and cancel renewal timers', async () => {
    const callOrder: string[] = [];
    const userA: UserView = {
      userId: 'user-a',
      email: 'a@toeic.vn',
      displayName: 'User A',
      role: 'LEARNER',
    };
    const userB: UserView = {
      userId: 'user-b',
      email: 'b@toeic.vn',
      displayName: 'User B',
      role: 'LEARNER',
    };
    const rbac: RbacAccess = { roles: ['LEARNER'], permissions: ['listening:private:write'] };

    mockedApiRequest.mockImplementation(async (url, init) => {
      if (url === '/ms/v1/identity/me') return getAuthToken() === 'jwt-user-b' ? userB : userA;
      if (url === '/ms/v1/identity/rbac/me') return rbac;
      if (url === '/ms/v1/contents/listening/media/media-auth-1/playback' && init?.method === 'DELETE') {
        callOrder.push(`DELETE:${getAuthToken()}`);
        return {} as never;
      }
      throw new Error(`Unexpected call: ${url}`);
    });

    setAuthToken('jwt-user-a');

    let latestAuth: ReturnType<typeof useAuth> | null = null;
    function Harness() {
      const auth = useAuth();
      latestAuth = auth;
      return <div data-testid="user">{auth.user?.email ?? 'none'}</div>;
    }

    render(
      <AuthProvider>
        <Harness />
      </AuthProvider>
    );

    vi.useRealTimers();
    await waitFor(() => {
      expect(screen.getByTestId('user')).toHaveTextContent('a@toeic.vn');
    });
    vi.useFakeTimers();

    const renewSpy = vi.fn().mockResolvedValue({
      sourceType: 'UPLOAD' as const,
      stream: {
        url: '/ms/v1/contents/listening/media/media-auth-1/stream',
        credential: 'COOKIE',
        expiresAt: new Date(Date.now() + 300_000).toISOString(),
        renewAfter: new Date(Date.now() + 240_000).toISOString(),
      },
    });

    await playbackRegistry.start({
      mediaId: 'media-auth-1',
      fetchPlayback: renewSpy,
    });
    expect(playbackRegistry.hasActive()).toBe(true);

    // Logout must send DELETE playback BEFORE clearing token
    await act(async () => {
      await latestAuth!.logout();
      callOrder.push(`AFTER_LOGOUT_TOKEN:${String(getAuthToken())}`);
    });

    expect(callOrder).toEqual([
      'DELETE:jwt-user-a',
      'AFTER_LOGOUT_TOKEN:null',
    ]);
    expect(playbackRegistry.hasActive()).toBe(false);

    // Renewal timer must be cancelled
    await vi.advanceTimersByTimeAsync(250_000);
    expect(renewSpy).toHaveBeenCalledTimes(1);

    // Account switch: User A active session -> login as User B clears playback with User A's token first
    await act(async () => {
      await latestAuth!.login({
        accessToken: 'jwt-user-a',
        tokenType: 'Bearer',
        expiresIn: 1800,
        user: userA,
      });
    });

    callOrder.length = 0;
    const renewSpy2 = vi.fn().mockResolvedValue({
      sourceType: 'UPLOAD' as const,
      stream: {
        url: '/ms/v1/contents/listening/media/media-auth-2/stream',
        credential: 'COOKIE',
        expiresAt: new Date(Date.now() + 300_000).toISOString(),
        renewAfter: new Date(Date.now() + 240_000).toISOString(),
      },
    });
    await playbackRegistry.start({
      mediaId: 'media-auth-2',
      fetchPlayback: renewSpy2,
    });

    // Customize mock to capture media-auth-2 DELETE
    mockedApiRequest.mockImplementation(async (url, init) => {
      if (url === '/ms/v1/identity/me') return userB;
      if (url === '/ms/v1/identity/rbac/me') return rbac;
      if (url === '/ms/v1/contents/listening/media/media-auth-2/playback' && init?.method === 'DELETE') {
        callOrder.push(`DELETE2:${getAuthToken()}`);
        return {} as never;
      }
      throw new Error(`Unexpected call: ${url}`);
    });

    await act(async () => {
      await latestAuth!.login({
        accessToken: 'jwt-user-b',
        tokenType: 'Bearer',
        expiresIn: 1800,
        user: userB,
      });
      callOrder.push(`AFTER_SWITCH_TOKEN:${String(getAuthToken())}`);
    });

    expect(callOrder).toEqual([
      'DELETE2:jwt-user-a',
      'AFTER_SWITCH_TOKEN:jwt-user-b',
    ]);
    expect(clearMediaPlayback).toBeDefined();
  });
});
