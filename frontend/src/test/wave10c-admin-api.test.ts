import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  adminGetStorage,
  adminGetUserUsage,
  adminListLessons,
  adminRestoreLesson,
  adminTakedownLesson,
  adminUpdateUserQuota,
} from '@/api/listening';
import { mapListeningErrorCode } from '@/features/listening/errors';
import { apiRequest } from '@/lib/api-client';

vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
}));

const mockApiRequest = vi.mocked(apiRequest);

afterEach(() => {
  vi.clearAllMocks();
});

describe('wave10c admin listening API', () => {
  it('calls GET /admin/lessons with encoded query params', async () => {
    mockApiRequest.mockResolvedValueOnce({
      items: [],
      page: 1,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    });

    await adminListLessons({
      scope: 'CATALOG',
      status: 'PUBLISHED',
      ownerId: '11111111-1111-1111-1111-111111111111',
      q: '  business  ',
      page: 1,
    });

    expect(mockApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/admin/lessons?scope=CATALOG&status=PUBLISHED&ownerId=11111111-1111-1111-1111-111111111111&q=business&page=1'
    );
  });

  it('calls POST /admin/lessons/{id}/takedown with version, reasonCode and note', async () => {
    mockApiRequest.mockResolvedValueOnce({});

    await adminTakedownLesson('lesson-1', {
      version: 3,
      reasonCode: 'COPYRIGHT',
      note: 'Vi phạm bản quyền',
    });

    expect(mockApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/admin/lessons/lesson-1/takedown',
      {
        method: 'POST',
        body: JSON.stringify({
          version: 3,
          reasonCode: 'COPYRIGHT',
          note: 'Vi phạm bản quyền',
        }),
      }
    );
  });

  it('calls POST /admin/lessons/{id}/restore with version', async () => {
    mockApiRequest.mockResolvedValueOnce({});

    await adminRestoreLesson('lesson-1', 4);

    expect(mockApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/admin/lessons/lesson-1/restore',
      {
        method: 'POST',
        body: JSON.stringify({ version: 4 }),
      }
    );
  });

  it('calls GET /admin/users/{userId}/usage', async () => {
    mockApiRequest.mockResolvedValueOnce({});

    await adminGetUserUsage('22222222-2222-2222-2222-222222222222');

    expect(mockApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/admin/users/22222222-2222-2222-2222-222222222222/usage'
    );
  });

  it('preserves omitted, null, and numeric fields in PUT /admin/users/{userId}/quota', async () => {
    mockApiRequest.mockResolvedValueOnce({});

    await adminUpdateUserQuota('22222222-2222-2222-2222-222222222222', {
      maxVideos: 25,
      maxFileBytes: null,
    });

    const [, options] = mockApiRequest.mock.calls[0];
    expect(options?.method).toBe('PUT');
    const parsed = JSON.parse(String(options?.body));
    expect(parsed).toEqual({
      maxVideos: 25,
      maxFileBytes: null,
    });
    expect('maxTotalBytes' in parsed).toBe(false);
  });

  it('calls GET /admin/storage', async () => {
    mockApiRequest.mockResolvedValueOnce({
      usedBytes: 100,
      capBytes: 1000,
      diskFreeBytes: 900,
    });

    await adminGetStorage();

    expect(mockApiRequest).toHaveBeenCalledWith(
      '/ms/v1/contents/listening/admin/storage'
    );
  });

  it('maps admin listening error codes to Vietnamese messages', () => {
    expect(mapListeningErrorCode('INVALID_STATE')).toContain('Trạng thái');
    expect(mapListeningErrorCode('STALE_VERSION')).toContain('cập nhật');
    expect(mapListeningErrorCode('VALIDATION_FAILED')).toContain('không hợp lệ');
    expect(mapListeningErrorCode('FORBIDDEN')).toContain('quyền');
  });
});
