import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { setAuthToken } from '@/lib/api-client';
import { deleteMedia, getMedia, getQuota, reserveUpload } from '@/api/listening';
import { NetworkError, uploadMediaContent, uploadVideo } from '@/lib/upload';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { ApiError } from '@/types/api';

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    getQuota: vi.fn(),
    reserveUpload: vi.fn(),
    getMedia: vi.fn(),
    deleteMedia: vi.fn(),
  };
});

interface MockXhrRecord {
  method: string;
  url: string;
  headers: Record<string, string>;
  body: unknown;
  aborted: boolean;
  instance: MockXMLHttpRequest;
}

const xhrRecords: MockXhrRecord[] = [];

class MockXMLHttpRequest {
  public upload: { onprogress: ((event: ProgressEvent) => void) | null } = {
    onprogress: null,
  };
  public onload: (() => void) | null = null;
  public onerror: (() => void) | null = null;
  public onabort: (() => void) | null = null;
  public ontimeout: (() => void) | null = null;
  public timeout = 0;
  public status = 0;
  public responseText = '';
  private record: MockXhrRecord = {
    method: '',
    url: '',
    headers: {},
    body: null,
    aborted: false,
    instance: this,
  };

  open(method: string, url: string): void {
    this.record.method = method;
    this.record.url = url;
  }

  setRequestHeader(name: string, value: string): void {
    this.record.headers[name] = value;
  }

  send(body: unknown): void {
    this.record.body = body;
    xhrRecords.push(this.record);
  }

  abort(): void {
    this.record.aborted = true;
    this.onabort?.();
  }

  emitProgress(loaded: number, total: number): void {
    this.upload.onprogress?.({
      lengthComputable: true,
      loaded,
      total,
    } as ProgressEvent);
  }

  emitLoad(status: number, jsonBody: unknown): void {
    this.status = status;
    this.responseText = typeof jsonBody === 'string' ? jsonBody : JSON.stringify(jsonBody);
    this.onload?.();
  }

  emitNetworkError(): void {
    this.onerror?.();
  }
}

describe('Wave 10B-3: XHR upload & reconciliation', () => {
  const mockedGetQuota = vi.mocked(getQuota);
  const mockedReserveUpload = vi.mocked(reserveUpload);
  const mockedGetMedia = vi.mocked(getMedia);
  const mockedDeleteMedia = vi.mocked(deleteMedia);
  const originalXhr = globalThis.XMLHttpRequest;

  beforeEach(() => {
    vi.clearAllMocks();
    xhrRecords.length = 0;
    globalThis.XMLHttpRequest = MockXMLHttpRequest as unknown as typeof XMLHttpRequest;
    localStorage.clear();
    sessionStorage.clear();
    setAuthToken('jwt-super-secret-token');

    mockedGetQuota.mockResolvedValue({
      tier: 'LEARNER',
      limits: {
        maxVideos: 3,
        maxFileBytes: 104_857_600,
        maxTotalBytes: 314_572_800,
      },
      usage: { videoCount: 0, usedBytes: 0 },
    });
    mockedReserveUpload.mockResolvedValue({
      mediaId: 'media-1',
      status: 'RESERVED',
      uploadUrl: '/ms/v1/contents/listening/media/uploads/media-1/content',
      maxBytes: 1024,
      expiresAt: '2026-12-01T00:30:00Z',
      quota: {
        tier: 'LEARNER',
        videoCount: 1,
        maxVideos: 3,
        usedBytes: 1024,
        maxTotalBytes: 314_572_800,
        maxFileBytes: 104_857_600,
      },
    });
    mockedDeleteMedia.mockResolvedValue(undefined);
  });

  afterEach(() => {
    globalThis.XMLHttpRequest = originalXhr;
    vi.useRealTimers();
    setAuthToken(null);
    localStorage.clear();
    sessionStorage.clear();
  });

  it('sends PUT with Authorization Bearer header (never JWT in URL), reports progress, and resolves READY', async () => {
    const file = new File([new Uint8Array(1024)], 'demo.mp4', { type: 'video/mp4' });
    const progressEvents: number[] = [];

    const promise = uploadVideo(file, {
      onProgress: (p) => progressEvents.push(p.percent),
    });

    await vi.waitFor(() => expect(xhrRecords).toHaveLength(1));

    const req = xhrRecords[0];
    expect(req.method).toBe('PUT');
    expect(req.url).toBe('/ms/v1/contents/listening/media/uploads/media-1/content');
    expect(req.url).not.toContain('jwt-super-secret-token');
    expect(req.url).not.toContain('token=');
    expect(req.headers['Authorization']).toBe('Bearer jwt-super-secret-token');
    expect(req.headers['Content-Type']).toBe('application/octet-stream');
    expect(req.body).toBe(file);

    req.instance.emitProgress(512, 1024);
    req.instance.emitProgress(1024, 1024);
    req.instance.emitLoad(200, {
      mediaId: 'media-1',
      status: 'READY',
      sizeBytes: 1024,
      faststart: true,
      warnings: [],
    });

    const result = await promise;
    expect(result.status).toBe('READY');
    expect(progressEvents).toEqual([50, 100]);
  });

  it('cancels XHR via AbortSignal and calls deleteMedia to avoid dangling reservations', async () => {
    const file = new File([new Uint8Array(1024)], 'demo.mp4', { type: 'video/mp4' });
    const controller = new AbortController();

    const promise = uploadVideo(file, { signal: controller.signal });
    await vi.waitFor(() => expect(xhrRecords).toHaveLength(1));

    controller.abort();
    await expect(promise).rejects.toMatchObject({ name: 'AbortError' });

    expect(xhrRecords[0].aborted).toBe(true);
    expect(mockedDeleteMedia).toHaveBeenCalledWith('media-1');
  });

  it('treats upload as READY when NetworkError occurs after server finalized READY', async () => {
    vi.useFakeTimers();
    const file = new File([new Uint8Array(2048)], 'demo.mp4', { type: 'video/mp4' });
    mockedGetMedia.mockResolvedValueOnce({
      mediaId: 'media-1',
      status: 'READY',
      sizeBytes: 2048,
      faststart: false,
      originalName: 'demo.mp4',
      rejectReason: null,
      createdAt: '2026-12-01T00:00:00Z',
      expiresAt: '2026-12-01T00:30:00Z',
    });

    const promise = uploadVideo(file, { reconcileBackoffMs: [1000, 2000, 4000] });
    await vi.advanceTimersByTimeAsync(0);
    expect(xhrRecords).toHaveLength(1);

    xhrRecords[0].instance.emitNetworkError();
    await vi.advanceTimersByTimeAsync(1000);

    const result = await promise;
    expect(mockedGetMedia).toHaveBeenCalledTimes(1);
    expect(result).toEqual({
      mediaId: 'media-1',
      status: 'READY',
      sizeBytes: 2048,
      faststart: false,
      warnings: ['NOT_FASTSTART'],
    });
  });

  it('retries from byte 0 when reconcile finds RESERVED after NetworkError', async () => {
    vi.useFakeTimers();
    const file = new File([new Uint8Array(2048)], 'demo.mp4', { type: 'video/mp4' });
    mockedGetMedia.mockResolvedValueOnce({
      mediaId: 'media-1',
      status: 'RESERVED',
      sizeBytes: null,
      faststart: null,
      originalName: 'demo.mp4',
      rejectReason: null,
      createdAt: '2026-12-01T00:00:00Z',
      expiresAt: '2026-12-01T00:30:00Z',
    });

    const promise = uploadVideo(file, { reconcileBackoffMs: [1000, 2000, 4000] });
    await vi.advanceTimersByTimeAsync(0);
    expect(xhrRecords).toHaveLength(1);

    xhrRecords[0].instance.emitNetworkError();
    await vi.advanceTimersByTimeAsync(1000);

    await vi.advanceTimersByTimeAsync(0);
    expect(xhrRecords).toHaveLength(2);
    expect(xhrRecords[1].body).toBe(file);

    xhrRecords[1].instance.emitLoad(200, {
      mediaId: 'media-1',
      status: 'READY',
      sizeBytes: 2048,
      faststart: true,
      warnings: [],
    });

    const result = await promise;
    expect(result.status).toBe('READY');
  });

  it('maps 409, 413, 415, and 507 responses cleanly to Vietnamese error messages', async () => {
    const file = new File([new Uint8Array(1024)], 'demo.mp4', { type: 'video/mp4' });

    const cases: Array<{ status: number; body: Record<string, unknown>; expectedPattern: RegExp }> = [
      {
        status: 409,
        body: { code: 'UPLOAD_IN_PROGRESS', message: 'Conflict', details: null },
        expectedPattern: /tiến trình khác/i,
      },
      {
        status: 413,
        body: { code: 'FILE_TOO_LARGE', message: 'Too large', details: null },
        expectedPattern: /giới hạn tối đa/i,
      },
      {
        status: 415,
        body: { code: 'INVALID_MP4', message: 'Invalid MP4', details: { reason: 'NO_MOOV' } },
        expectedPattern: /moov/i,
      },
      {
        status: 507,
        body: { code: 'STORAGE_FULL', message: 'Full', details: { reason: 'DISK_FREE' } },
        expectedPattern: /dung lượng trống/i,
      },
    ];

    for (const c of cases) {
      const p = uploadMediaContent('media-1', file);
      const latest = xhrRecords[xhrRecords.length - 1];
      latest.instance.emitLoad(c.status, c.body);

      let caught: unknown;
      try {
        await p;
      } catch (err) {
        caught = err;
      }
      expect(caught).toBeInstanceOf(ApiError);
      expect(getListeningErrorMessage(caught)).toMatch(c.expectedPattern);
    }

    // Verify NetworkError class is distinct when XHR fails at transport layer
    const netPromise = uploadMediaContent('media-1', file);
    xhrRecords[xhrRecords.length - 1].instance.emitNetworkError();
    await expect(netPromise).rejects.toBeInstanceOf(NetworkError);
  });
});
