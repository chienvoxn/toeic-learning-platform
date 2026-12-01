import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import * as listeningApi from '@/api/listening';
import { AdminListeningPage } from '@/pages/admin/listening/AdminListeningPage';
import { AdminLayout } from '@/layouts/AdminLayout';
import { RoleGuard } from '@/components/navigation/RoleGuard';
import { AdminLessonItem, UserUsageResponse } from '@/types/listening';

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>(
    '@/api/listening'
  );
  return {
    ...actual,
    adminListLessons: vi.fn(),
    adminTakedownLesson: vi.fn(),
    adminRestoreLesson: vi.fn(),
    adminGetUserUsage: vi.fn(),
    adminUpdateUserQuota: vi.fn(),
    adminGetStorage: vi.fn(),
    startLessonPlayback: vi.fn(),
    getLesson: vi.fn(),
  };
});

const mockUseAuth = vi.fn();
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => mockUseAuth(),
}));

const samplePublished: AdminLessonItem = {
  id: '11111111-1111-1111-1111-111111111111',
  scope: 'CATALOG',
  status: 'PUBLISHED',
  title: 'Business Meeting <script>alert(1)</script>',
  description: 'Mô tả bài nghe',
  topic: 'BUSINESS',
  level: 'INTERMEDIATE',
  source: { type: 'UPLOAD' },
  sizeBytes: 5 * 1024 * 1024,
  ownerUserId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
  version: 2,
  createdAt: '2026-11-30T10:00:00Z',
  updatedAt: '2026-11-30T10:00:00Z',
  publishedAt: '2026-11-30T10:00:00Z',
};

const sampleTakenDown: AdminLessonItem = {
  id: '22222222-2222-2222-2222-222222222222',
  scope: 'PRIVATE',
  status: 'TAKEN_DOWN',
  title: 'YouTube Lesson Removed',
  description: null,
  topic: 'TRAVEL',
  level: 'BEGINNER',
  source: { type: 'YOUTUBE' },
  sizeBytes: null,
  ownerUserId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
  version: 5,
  createdAt: '2026-11-30T10:00:00Z',
  updatedAt: '2026-11-30T10:00:00Z',
  publishedAt: null,
};

const sampleDeleted: AdminLessonItem = {
  ...samplePublished,
  id: '33333333-3333-3333-3333-333333333333',
  status: 'DELETED',
  title: 'Deleted Lesson',
};

const sampleUsage: UserUsageResponse = {
  userId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
  usage: { videoCount: 2, usedBytes: 10 * 1024 * 1024 },
  overrides: { maxVideos: 10, maxFileBytes: null, maxTotalBytes: null },
  effectiveLimits: {
    LEARNER: {
      maxVideos: 10,
      maxFileBytes: 50 * 1024 * 1024,
      maxTotalBytes: 200 * 1024 * 1024,
    },
    TEACHER: {
      maxVideos: 10,
      maxFileBytes: 100 * 1024 * 1024,
      maxTotalBytes: 500 * 1024 * 1024,
    },
  },
};

beforeEach(() => {
  mockUseAuth.mockReturnValue({
    user: {
      id: 'admin-1',
      email: 'admin@toeic.local',
      displayName: 'Admin',
      roles: ['ADMIN'],
    },
    isAuthenticated: true,
    isLoading: false,
    hasRole: (role: string) => role === 'ADMIN',
    hasPermission: () => true,
    logout: vi.fn(),
  });
});

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
  vi.useRealTimers();
});

describe('wave10c AdminListeningPage', () => {
  it('renders lessons, escapes HTML strings, shows no play button, and never calls playback', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [samplePublished, sampleTakenDown, sampleDeleted],
      page: 0,
      size: 20,
      totalItems: 3,
      totalPages: 1,
    });

    render(<AdminListeningPage />);

    const htmlTitle = await screen.findByText(
      'Business Meeting <script>alert(1)</script>'
    );
    expect(htmlTitle.tagName).toBe('TD');
    expect(document.querySelector('script')).toBeNull();

    expect(screen.queryByRole('button', { name: /phát/i })).toBeNull();
    expect(listeningApi.startLessonPlayback).not.toHaveBeenCalled();
    expect(listeningApi.getLesson).not.toHaveBeenCalled();

    const rows = screen.getAllByRole('row');
    // Row 1: PUBLISHED -> Gỡ bài, no Khôi phục
    expect(within(rows[1]).getByRole('button', { name: 'Gỡ bài' })).toBeTruthy();
    expect(within(rows[1]).queryByRole('button', { name: 'Khôi phục' })).toBeNull();

    // Row 2: TAKEN_DOWN -> Khôi phục, no Gỡ bài
    expect(within(rows[2]).getByRole('button', { name: 'Khôi phục' })).toBeTruthy();
    expect(within(rows[2]).queryByRole('button', { name: 'Gỡ bài' })).toBeNull();

    // Row 3: DELETED -> neither Gỡ bài nor Khôi phục
    expect(within(rows[3]).queryByRole('button', { name: 'Gỡ bài' })).toBeNull();
    expect(within(rows[3]).queryByRole('button', { name: 'Khôi phục' })).toBeNull();
  });

  it('validates owner UUID client-side without calling API and debounces search', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    });

    render(<AdminListeningPage />);
    await screen.findByText('Không có bài nghe nào phù hợp.');
    const initialCalls = vi.mocked(listeningApi.adminListLessons).mock.calls.length;

    const ownerInput = screen.getByLabelText('Chủ sở hữu (UUID)');
    fireEvent.change(ownerInput, { target: { value: 'not-a-uuid' } });

    expect(
      screen.getByText('Mã chủ sở hữu phải đúng định dạng UUID.')
    ).toBeTruthy();
    expect(vi.mocked(listeningApi.adminListLessons).mock.calls.length).toBe(
      initialCalls
    );

    fireEvent.change(ownerInput, { target: { value: '' } });
    const searchInput = screen.getByLabelText('Tìm theo tiêu đề');
    fireEvent.change(searchInput, { target: { value: 'toeic' } });

    await waitFor(() => {
      expect(listeningApi.adminListLessons).toHaveBeenLastCalledWith(
        expect.objectContaining({ q: 'toeic', page: 0 })
      );
    });
  });

  it('handles takedown validation, submission, and STALE_VERSION refresh', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [samplePublished],
      page: 0,
      size: 20,
      totalItems: 1,
      totalPages: 1,
    });

    render(<AdminListeningPage />);
    await screen.findByText(samplePublished.title);

    fireEvent.click(screen.getByRole('button', { name: 'Gỡ bài' }));
    const dialog = screen.getByRole('dialog');

    fireEvent.click(within(dialog).getByRole('button', { name: 'Xác nhận gỡ bài' }));
    expect(within(dialog).getByText('Vui lòng chọn lý do gỡ bài.')).toBeTruthy();

    fireEvent.change(within(dialog).getByLabelText(/Lý do gỡ bài/), {
      target: { value: 'COPYRIGHT' },
    });
    fireEvent.change(within(dialog).getByLabelText(/Ghi chú kiểm duyệt/), {
      target: { value: 'Bản quyền' },
    });

    vi.mocked(listeningApi.adminTakedownLesson).mockRejectedValueOnce({
      status: 409,
      data: { code: 'STALE_VERSION', message: 'Stale' },
    });

    fireEvent.click(within(dialog).getByRole('button', { name: 'Xác nhận gỡ bài' }));

    await waitFor(() => {
      expect(listeningApi.adminTakedownLesson).toHaveBeenCalledWith(
        samplePublished.id,
        {
          version: samplePublished.version,
          reasonCode: 'COPYRIGHT',
          note: 'Bản quyền',
        }
      );
    });

    expect(
      await screen.findByText(
        'Dữ liệu đã được cập nhật ở nơi khác. Vui lòng tải lại trang và thử lại.'
      )
    ).toBeTruthy();
  });

  it('restores a TAKEN_DOWN lesson when confirmed', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [sampleTakenDown],
      page: 0,
      size: 20,
      totalItems: 1,
      totalPages: 1,
    });
    vi.mocked(listeningApi.adminRestoreLesson).mockResolvedValueOnce({
      ...sampleTakenDown,
      status: 'PUBLISHED',
      version: 6,
    });

    render(<AdminListeningPage />);
    await screen.findByText(sampleTakenDown.title);

    fireEvent.click(screen.getByRole('button', { name: 'Khôi phục' }));
    const dialog = screen.getByRole('dialog');
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Xác nhận khôi phục' })
    );

    await waitFor(() => {
      expect(listeningApi.adminRestoreLesson).toHaveBeenCalledWith(
        sampleTakenDown.id,
        sampleTakenDown.version
      );
    });
  });

  describe('pagination after moderation', () => {
    afterEach(() => {
      vi.mocked(listeningApi.adminListLessons).mockReset();
      vi.mocked(listeningApi.adminTakedownLesson).mockReset();
      vi.mocked(listeningApi.adminRestoreLesson).mockReset();
    });

    it.each([
      { button: 'Gỡ bài', item: samplePublished, nextStatus: 'TAKEN_DOWN' as const },
      { button: 'Khôi phục', item: sampleTakenDown, nextStatus: 'PUBLISHED' as const },
    ])('returns to the last available page after $button', async ({ button, item, nextStatus }) => {
      const first = { ...item, id: '44444444-4444-4444-4444-444444444444', title: 'First page' };
      const second = { ...item, id: '55555555-5555-5555-5555-555555555555', title: 'Previous page' };
      const lessonsByPage = [first, second, item];
      let moderated = false;
      const listLessons = vi.mocked(listeningApi.adminListLessons);
      listLessons.mockImplementation(async ({ page = 0 } = {}) => ({
        items: moderated && page >= 2 ? [] : lessonsByPage.slice(page, page + 1),
        page,
        size: 20,
        totalItems: moderated ? 40 : 41,
        totalPages: moderated ? 2 : 3,
      }));
      const mutation = nextStatus === 'TAKEN_DOWN'
        ? vi.mocked(listeningApi.adminTakedownLesson)
        : vi.mocked(listeningApi.adminRestoreLesson);
      mutation.mockImplementationOnce(async () => {
        moderated = true;
        return { ...item, status: nextStatus, version: item.version + 1 };
      });

      render(<AdminListeningPage />);
      fireEvent.change(screen.getByLabelText('Trạng thái'), { target: { value: item.status } });
      fireEvent.change(screen.getByLabelText('Tìm theo tiêu đề'), { target: { value: 'lesson' } });
      await waitFor(() => {
        expect(listLessons).toHaveBeenLastCalledWith(
          expect.objectContaining({ status: item.status, q: 'lesson', page: 0 })
        );
      });
      await screen.findByText(first.title);
      fireEvent.click(await screen.findByRole('button', { name: 'Trang sau' }));
      await screen.findByText(second.title);
      fireEvent.click(screen.getByRole('button', { name: 'Trang sau' }));
      await screen.findByText(item.title);
      fireEvent.click(screen.getByRole('button', { name: button }));
      const dialog = screen.getByRole('dialog');
      if (nextStatus === 'TAKEN_DOWN') {
        fireEvent.change(within(dialog).getByLabelText(/Lý do gỡ bài/), {
          target: { value: 'COPYRIGHT' },
        });
      }
      fireEvent.click(within(dialog).getByRole('button', { name: /^Xác nhận/ }));

      await waitFor(() => {
        expect(listLessons.mock.calls.slice(-2).map(([params]) => params?.page)).toEqual([2, 1]);
      });
      await screen.findByText(second.title);
      const next = screen.getByRole<HTMLButtonElement>('button', { name: 'Trang sau' });
      expect(next.disabled).toBe(true);
      expect(screen.queryByRole('cell', { name: item.title })).toBeNull();
    });
  });

  it('looks up user quota, sends only changed/null fields, and validates bounds', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    });
    vi.mocked(listeningApi.adminGetUserUsage).mockResolvedValueOnce(sampleUsage);
    vi.mocked(listeningApi.adminUpdateUserQuota).mockResolvedValueOnce({
      ...sampleUsage,
      overrides: { maxVideos: null, maxFileBytes: 20 * 1024 * 1024, maxTotalBytes: null },
    });

    render(<AdminListeningPage />);
    fireEvent.click(screen.getByRole('tab', { name: 'Hạn mức người dùng' }));

    const userInput = screen.getByLabelText('Mã người dùng (UUID)');
    fireEvent.change(userInput, {
      target: { value: sampleUsage.userId },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Tra cứu' }));

    await screen.findByText('Hạn mức hiệu lực — LEARNER');
    expect(screen.getByText('Hạn mức hiệu lực — TEACHER')).toBeTruthy();

    // Clear maxVideos override -> sends null, set maxFileMb = 20 -> sends bytes, leave maxTotalMb untouched
    const clearButtons = screen.getAllByRole('button', { name: 'Xóa ghi đè' });
    fireEvent.click(clearButtons[0]);
    fireEvent.change(screen.getByLabelText('Dung lượng mỗi tệp (MB)'), {
      target: { value: '20' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Lưu hạn mức' }));

    await waitFor(() => {
      expect(listeningApi.adminUpdateUserQuota).toHaveBeenCalledWith(
        sampleUsage.userId,
        {
          maxVideos: null,
          maxFileBytes: 20 * 1024 * 1024,
        }
      );
    });
  });

  it('does not resend unchanged rounded MB overrides when editing another quota field', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    });
    const nonWholeUsage: UserUsageResponse = {
      ...sampleUsage,
      overrides: {
        maxVideos: 5,
        maxFileBytes: 1_500_000,
        maxTotalBytes: 3_500_000,
      },
    };
    vi.mocked(listeningApi.adminGetUserUsage).mockResolvedValueOnce(nonWholeUsage);
    vi.mocked(listeningApi.adminUpdateUserQuota).mockResolvedValueOnce({
      ...nonWholeUsage,
      overrides: {
        ...nonWholeUsage.overrides,
        maxVideos: 8,
      },
    });

    render(<AdminListeningPage />);
    fireEvent.click(screen.getByRole('tab', { name: 'Hạn mức người dùng' }));

    fireEvent.change(screen.getByLabelText('Mã người dùng (UUID)'), {
      target: { value: nonWholeUsage.userId },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Tra cứu' }));

    await screen.findByText('Hạn mức hiệu lực — LEARNER');

    fireEvent.change(screen.getByLabelText('Số video tối đa'), {
      target: { value: '8' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Lưu hạn mức' }));

    await waitFor(() => {
      expect(listeningApi.adminUpdateUserQuota).toHaveBeenCalledWith(
        nonWholeUsage.userId,
        { maxVideos: 8 }
      );
    });
  });

  it('displays storage usage, percentage, refresh, and 503 error', async () => {
    vi.mocked(listeningApi.adminListLessons).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    });
    vi.mocked(listeningApi.adminGetStorage)
      .mockResolvedValueOnce({
        usedBytes: 500 * 1024 * 1024,
        capBytes: 1000 * 1024 * 1024,
        diskFreeBytes: 2000 * 1024 * 1024,
      })
      .mockRejectedValueOnce({ status: 503 });

    render(<AdminListeningPage />);
    fireEvent.click(screen.getByRole('tab', { name: 'Dung lượng lưu trữ' }));

    expect(await screen.findByText('50%')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Làm mới' }));
    expect(
      await screen.findByText(
        'Hệ thống lưu trữ media tạm thời không khả dụng. Vui lòng thử lại sau.'
      )
    ).toBeTruthy();
  });

  it('renders AdminLayout nav link and blocks non-ADMIN via RoleGuard', () => {
    render(
      <MemoryRouter initialEntries={['/admin/listening']}>
        <Routes>
          <Route path="/admin" element={<AdminLayout />}>
            <Route path="listening" element={<div>Admin Listening Mock</div>} />
          </Route>
        </Routes>
      </MemoryRouter>
    );

    const navLink = screen.getByRole('link', { name: 'Kiểm duyệt bài nghe' });
    expect(navLink.getAttribute('href')).toBe('/admin/listening');

    cleanup();

    mockUseAuth.mockReturnValue({
      user: {
        id: 'learner-1',
        email: 'learner@toeic.local',
        displayName: 'Learner',
        roles: ['LEARNER'],
      },
      isAuthenticated: true,
      isLoading: false,
      hasRole: (role: string) => role === 'LEARNER',
      hasPermission: () => false,
      logout: vi.fn(),
    });

    render(
      <MemoryRouter initialEntries={['/admin/listening']}>
        <Routes>
          <Route
            path="/admin/listening"
            element={
              <RoleGuard requiredRole="ADMIN">
                <div>Protected Admin Content</div>
              </RoleGuard>
            }
          />
          <Route path="/learner/dashboard" element={<div>Learner Home</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.queryByText('Protected Admin Content')).toBeNull();
  });
});
