import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { archiveLesson, deleteLesson, getLesson, getQuota, listMyCatalogLessons, listMyLessons, publishLesson, restoreLesson } from '@/api/listening';
import { router } from '@/app/router';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import type { CatalogLessonDetail, LessonDetail } from '@/types/listening';

const auth = vi.hoisted(() => ({ role: 'TEACHER' }));
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'giang-vien', displayName: 'Giảng viên mẫu', role: auth.role, roles: [auth.role] },
    isAuthenticated: true,
    isLoading: false,
    hasRole: (role: string) => auth.role === role,
    hasPermission: () => true,
    logout: vi.fn(),
  }),
}));
vi.mock('@/lib/api-client', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/api-client')>()),
  apiRequest: vi.fn(),
}));
vi.mock('@/api/listening', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/listening')>()),
  getLesson: vi.fn(),
  getQuota: vi.fn(),
  listMyCatalogLessons: vi.fn(),
  listMyLessons: vi.fn(),
  publishLesson: vi.fn(),
  archiveLesson: vi.fn(),
  restoreLesson: vi.fn(),
  deleteLesson: vi.fn(),
}));

const draft: CatalogLessonDetail = {
  id: 'mau', scope: 'CATALOG', status: 'DRAFT', title: 'Cuộc họp mẫu', description: null,
  topic: 'OFFICE', level: 'BEGINNER', source: { type: 'YOUTUBE' },
  transcript: { available: false, segmentCount: 0 }, linkedQuiz: null, isOwner: true, version: 4,
  createdAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-01T00:00:00Z', publishedAt: null,
};
const published: CatalogLessonDetail = { ...draft, status: 'PUBLISHED', version: 5 };
const archived: CatalogLessonDetail = { ...draft, status: 'ARCHIVED', version: 6 };
const takenDown = { ...draft, status: 'TAKEN_DOWN', version: 7, reasonCode: 'COPYRIGHT', note: 'Ghi chú nội bộ' } as const;
const mockMine = vi.mocked(listMyCatalogLessons);
const mockPublish = vi.mocked(publishLesson);
const mockArchive = vi.mocked(archiveLesson);
const mockRestore = vi.mocked(restoreLesson);
const mockDelete = vi.mocked(deleteLesson);

function page(lesson: CatalogLessonDetail) {
  return { items: [lesson], total: 1, size: 20, page: 0 };
}

function renderTeacher(path = '/teacher/listening') {
  const routes = router.routes.filter((route) => route.path === '/teacher' || route.path === '/');
  const memoryRouter = createMemoryRouter(routes, { initialEntries: [path] });
  render(<RouterProvider router={memoryRouter} />);
  return memoryRouter;
}

async function openStatus(label: string) {
  await selectCatalog();
  fireEvent.keyDown(screen.getByRole('tab', { name: label }), { key: 'Enter' });
  await screen.findByRole('heading', { name: draft.title });
}

async function selectCatalog() {
  fireEvent.change(await screen.findByRole('combobox', { name: 'Phạm vi bài nghe' }), { target: { value: 'CATALOG' } });
}

beforeEach(() => {
  vi.resetAllMocks();
  auth.role = 'TEACHER';
  vi.mocked(listMyLessons).mockResolvedValue({ items: [], total: 0, size: 20, page: 0 });
  mockMine.mockImplementation(async ({ status } = {}) => {
    if (status === 'PUBLISHED') return page(published);
    if (status === 'ARCHIVED') return page(archived);
    if (status === 'TAKEN_DOWN') return page(takenDown);
    return page(draft);
  });
  mockPublish.mockResolvedValue(published);
  mockArchive.mockResolvedValue(archived);
  mockRestore.mockResolvedValue(published);
  mockDelete.mockResolvedValue(undefined);
});

describe('Danh sách bài nghe của giảng viên', () => {
  it('hiển thị tab Nháp, mục điều hướng, đường dẫn soạn bài và gửi phiên bản khi xuất bản', async () => {
    renderTeacher();
    await selectCatalog();
    expect(await screen.findByRole('heading', { name: draft.title })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Bài nghe' })).toHaveAttribute('href', '/teacher/listening');
    expect(screen.getByRole('link', { name: 'Tạo bài mới' })).toHaveAttribute('href', '/teacher/listening/new');
    expect(screen.getByRole('link', { name: 'Chỉnh sửa' })).toHaveAttribute('href', '/teacher/listening/mau/edit');
    expect(screen.getByRole('tab', { name: 'Nháp', selected: true })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Xóa' })).toBeEnabled();
    expect(mockMine).toHaveBeenCalledWith({ status: 'DRAFT', page: 0 });
    fireEvent.click(screen.getByRole('button', { name: 'Xuất bản' }));
    expect(await screen.findByText('Đã xuất bản bài nghe.')).toBeInTheDocument();
    expect(mockPublish).toHaveBeenCalledWith(draft.id, draft.version);
    await waitFor(() => expect(mockMine).toHaveBeenCalledTimes(2));
  });

  it('vô hiệu hóa xuất bản nếu thiếu chủ đề hoặc trình độ', async () => {
    mockMine.mockResolvedValueOnce(page({ ...draft, topic: null }));
    renderTeacher();
    await selectCatalog();
    expect(await screen.findByRole('button', { name: 'Xuất bản' })).toBeDisabled();
    expect(screen.getByText('Cần chọn chủ đề và trình độ trước khi xuất bản.')).toBeInTheDocument();
    expect(mockPublish).not.toHaveBeenCalled();
  });

  it('xác nhận lưu trữ bài đã xuất bản và gửi phiên bản', async () => {
    renderTeacher();
    await openStatus('Đã xuất bản');
    expect(mockMine).toHaveBeenLastCalledWith({ status: 'PUBLISHED', page: 0 });
    expect(screen.getByRole('link', { name: 'Chỉnh sửa' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Xóa' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Xuất bản' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Lưu trữ' }));
    const dialog = screen.getByRole('dialog', { name: 'Xác nhận lưu trữ bài nghe' });
    expect(mockArchive).not.toHaveBeenCalled();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Lưu trữ bài nghe' }));
    expect(await screen.findByText('Đã lưu trữ bài nghe.')).toBeInTheDocument();
    expect(mockArchive).toHaveBeenCalledWith(published.id, published.version);
  });

  it('khôi phục bài lưu trữ bằng đúng phiên bản', async () => {
    renderTeacher();
    await openStatus('Đã lưu trữ');
    expect(mockMine).toHaveBeenLastCalledWith({ status: 'ARCHIVED', page: 0 });
    expect(screen.queryByRole('link', { name: 'Chỉnh sửa' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Xóa' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Khôi phục' }));
    expect(await screen.findByText('Đã khôi phục bài nghe.')).toBeInTheDocument();
    expect(mockRestore).toHaveBeenCalledWith(archived.id, archived.version);
  });

  it('ẩn lý do gỡ và chỉ cho xóa sau khi xác nhận', async () => {
    renderTeacher();
    await openStatus('Bị gỡ');
    expect(mockMine).toHaveBeenLastCalledWith({ status: 'TAKEN_DOWN', page: 0 });
    expect(screen.getByText('Bị quản trị viên gỡ')).toBeInTheDocument();
    expect(screen.queryByText(/COPYRIGHT|Ghi chú nội bộ/)).toBeNull();
    expect(screen.queryByRole('link', { name: 'Chỉnh sửa' })).toBeNull();
    expect(screen.queryByRole('button', { name: /^(Xuất bản|Lưu trữ|Khôi phục)$/ })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Xóa' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Hủy bỏ' }));
    expect(mockDelete).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Xóa' }));
    fireEvent.click(within(screen.getByRole('dialog', { name: 'Xác nhận xóa bài nghe' })).getByRole('button', { name: 'Xóa bài nghe' }));
    expect(await screen.findByText('Đã xóa bài nghe.')).toBeInTheDocument();
    expect(mockDelete).toHaveBeenCalledWith(takenDown.id);
  });

  it('báo xung đột, tải lại và gửi phiên bản mới ở lần thử tiếp theo', async () => {
    mockPublish.mockRejectedValueOnce(new ApiError(409, 'Stale', { code: 'STALE_VERSION' }));
    mockMine.mockResolvedValueOnce(page(draft)).mockResolvedValueOnce(page({ ...draft, version: 9, title: 'Tiêu đề mới' }));
    renderTeacher();
    await selectCatalog();
    fireEvent.click(await screen.findByRole('button', { name: 'Xuất bản' }));
    expect(await screen.findByText(/Bài nghe đã được cập nhật ở nơi khác/)).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Tiêu đề mới' })).toBeInTheDocument();
    const publish = screen.getByRole('button', { name: 'Xuất bản' });
    await waitFor(() => expect(publish).toBeEnabled());
    fireEvent.click(publish);
    await waitFor(() => expect(mockPublish).toHaveBeenLastCalledWith(draft.id, 9));
  });

  it('chặn người không có vai trò giảng viên trước khi gọi API', async () => {
    auth.role = 'LEARNER';
    const memoryRouter = renderTeacher();
    await waitFor(() => expect(memoryRouter.state.location.pathname).toBe('/403'));
    expect(mockMine).not.toHaveBeenCalled();
    expect(listMyLessons).not.toHaveBeenCalled();
  });

  it.each([
    ['/teacher/listening/new', 'Soạn bài nghe mới', 'Lưu nháp'],
    ['/teacher/listening/mau/edit', 'Chỉnh sửa bài nghe', 'Lưu thông tin'],
  ])('hiển thị trình soạn bài tại %s', async (path, title, saveLabel) => {
    vi.mocked(getLesson).mockResolvedValue(draft as unknown as LessonDetail);
    vi.mocked(getQuota).mockResolvedValue({
      tier: 'TEACHER',
      limits: { maxVideos: 10, maxFileBytes: 1024, maxTotalBytes: 10240 },
      usage: { videoCount: 0, usedBytes: 0 },
    });
    vi.mocked(apiRequest).mockResolvedValue([]);
    renderTeacher(path);
    const studio = within(await screen.findByRole('main', {}, { timeout: 5_000 }));
    expect(await studio.findByRole('heading', { name: title })).toBeInTheDocument();
    expect(await studio.findByRole('button', { name: saveLabel })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Quay lại bài nghe' })).toHaveAttribute('href', '/teacher/listening');
    expect(mockMine).not.toHaveBeenCalled();
  }, 10_000);
});
