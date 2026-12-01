import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  archiveLesson, deleteLesson, extractListeningErrorPayload, listCatalog,
  listMyCatalogLessons, publishLesson, restoreLesson,
} from '@/api/listening';
import { setAuthToken } from '@/lib/api-client';

const endpoint = '/ms/v1/contents/listening/lessons';
const empty = { items: [], page: 0, size: 20, total: 0 };
const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  setAuthToken(null);
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  setAuthToken(null);
  vi.unstubAllGlobals();
});

function respond(body: unknown, status = 200) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  }));
}

describe('Hợp đồng API thư viện luyện nghe', () => {
  it('gọi danh mục công khai với bộ lọc, phân trang và không cần token', async () => {
    respond(empty);
    await expect(listCatalog({ topic: 'OFFICE', level: 'BEGINNER', source: 'UPLOAD', q: 'họp & lịch', page: 0 }))
      .resolves.toEqual(empty);
    const [url, options] = fetchMock.mock.calls[0];
    expect(url).toBe(`${endpoint}?topic=OFFICE&level=BEGINNER&source=UPLOAD&q=h%E1%BB%8Dp+%26+l%E1%BB%8Bch&page=0`);
    expect(options?.method ?? 'GET').toBe('GET');
    expect(new Headers(options?.headers).has('Authorization')).toBe(false);
  });

  it('luôn lọc danh sách của chủ bằng scope=CATALOG', async () => {
    setAuthToken('test-session');
    respond(empty);
    respond(empty);
    await listMyCatalogLessons();
    await listMyCatalogLessons({ status: 'TAKEN_DOWN', page: 2 });
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      `${endpoint}/mine?scope=CATALOG`,
      `${endpoint}/mine?scope=CATALOG&status=TAKEN_DOWN&page=2`,
    ]);
    expect(new Headers(fetchMock.mock.calls[1][1]?.headers).get('Authorization')).toBe('Bearer test-session');
  });

  it.each([
    { action: 'publish', run: publishLesson },
    { action: 'archive', run: archiveLesson },
    { action: 'restore', run: restoreLesson },
  ])('gửi POST $action với phiên bản hiện tại', async ({ action, run }) => {
    const body = { id: 'bài/01', version: 8, linkedQuiz: { quizId: 'q1', title: 'Đề mẫu', part: 2 } };
    respond(body);
    await expect(run('bài/01', 7)).resolves.toEqual(body);
    expect(fetchMock).toHaveBeenCalledWith(`${endpoint}/b%C3%A0i%2F01/${action}`, expect.objectContaining({
      method: 'POST', body: '{"version":7}',
    }));
  });

  it('xóa bằng DELETE theo ID', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));
    await deleteLesson('bài/01');
    expect(fetchMock).toHaveBeenCalledWith(`${endpoint}/b%C3%A0i%2F01`, expect.objectContaining({ method: 'DELETE' }));
    expect(fetchMock.mock.calls[0][1]?.body).toBeUndefined();
  });

  it('giữ mã lỗi 409 và chi tiết phiên bản', async () => {
    respond({ code: 'STALE_VERSION', message: 'Version conflict', details: { currentVersion: 8 } }, 409);
    const payload = await publishLesson('bài-01', 7).catch(extractListeningErrorPayload);
    expect(payload).toMatchObject({ status: 409, code: 'STALE_VERSION', details: { currentVersion: 8 } });
  });

  it('trả lỗi 401 của thư viện mà không chuyển trang', async () => {
    const location = window.location.href;
    respond({ code: 'UNAUTHORIZED', message: 'Unauthorized' }, 401);
    await expect(listCatalog()).rejects.toMatchObject({ status: 401 });
    expect(fetchMock.mock.calls[0][0]).toBe(endpoint);
    expect(window.location.href).toBe(location);
  });
});
