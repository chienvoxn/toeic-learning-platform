import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, MemoryRouter, RouterProvider } from 'react-router-dom';
import { listCatalog } from '@/api/listening';
import { router } from '@/app/router';
import { ListeningCatalogPage } from '@/pages/public/listening/ListeningCatalogPage';
import { ApiError } from '@/types/api';
import type { CatalogEntry } from '@/types/listening';

const auth = vi.hoisted(() => ({ isAuthenticated: false }));
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({ ...auth, isLoading: false, hasRole: () => false, logout: vi.fn() }),
}));
vi.mock('@/api/listening', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/listening')>()),
  listCatalog: vi.fn(),
}));

const lesson: CatalogEntry = {
  id: 'mau-01',
  title: '<b>Cuộc họp</b>',
  description: '<i>Lịch làm việc</i>',
  topic: 'OFFICE',
  level: 'INTERMEDIATE',
  source: { type: 'UPLOAD' },
  publishedAt: '2026-12-01T00:00:00Z',
  hasTranscript: true,
  hasLinkedQuiz: true,
};
const mockCatalog = vi.mocked(listCatalog);

function renderPublic(path: string, previousEntry?: string) {
  const publicRoutes = router.routes.filter((route) => route.path === '/');
  const memoryRouter = createMemoryRouter([
    ...publicRoutes,
    { path: '/learner/listening/:lessonId', element: <h1>Trang phát thử nghiệm</h1> },
  ], { initialEntries: previousEntry ? [previousEntry, path] : [path] });
  const view = render(<RouterProvider router={memoryRouter} />);
  return { ...view, memoryRouter };
}

beforeEach(() => {
  auth.isAuthenticated = false;
  mockCatalog.mockReset().mockImplementation(async ({ page = 0 } = {}) => ({
    items: [page === 0 ? lesson : { ...lesson, title: 'Bài ở trang 2' }],
    page, size: 1, total: 2,
  }));
});
afterEach(() => vi.useRealTimers());

describe('Thư viện luyện nghe công khai', () => {
  it('hiển thị điều hướng, bài nghe và chuỗi HTML dưới dạng văn bản', async () => {
    const { container } = renderPublic('/listening');
    expect(await screen.findByRole('heading', { name: 'Thư viện luyện nghe' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Luyện nghe' })).toHaveAttribute('href', '/listening');
    expect(await screen.findByText(lesson.title)).toBeInTheDocument();
    expect(screen.getByText('<i>Lịch làm việc</i>')).toBeInTheDocument();
    expect(screen.getByText('Văn phòng', { selector: 'span' })).toBeInTheDocument();
    expect(screen.getByText('Video MP4', { selector: 'span' })).toBeInTheDocument();
    expect(screen.getByText('Có bản chép lời')).toBeInTheDocument();
    expect(screen.getByText('Có bài thi liên kết')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Xem bài nghe <b>Cuộc họp</b>' })).toHaveAttribute('href', '/listening/mau-01');
    expect(container.querySelector('video, audio, iframe, b, i')).toBeNull();
  });

  it('gọi API khi đổi trang hoặc bộ lọc và quay về trang đầu khi lọc', async () => {
    renderPublic('/listening');
    fireEvent.click(await screen.findByRole('button', { name: 'Trang sau' }));
    expect(await screen.findByText('Bài ở trang 2')).toBeInTheDocument();
    expect(mockCatalog).toHaveBeenLastCalledWith({ page: 1 });

    fireEvent.change(screen.getByRole('combobox', { name: 'Chủ đề' }), { target: { value: 'TRAVEL' } });
    fireEvent.change(screen.getByRole('combobox', { name: 'Trình độ' }), { target: { value: 'BEGINNER' } });
    fireEvent.change(screen.getByRole('combobox', { name: 'Nguồn' }), { target: { value: 'YOUTUBE' } });
    await waitFor(() => expect(mockCatalog).toHaveBeenLastCalledWith({
      page: 0, topic: 'TRAVEL', level: 'BEGINNER', source: 'YOUTUBE',
    }));
  });

  it('chờ nhập 300 ms trước khi tìm và giới hạn từ khóa 120 ký tự', async () => {
    vi.useFakeTimers();
    render(<MemoryRouter><ListeningCatalogPage /></MemoryRouter>);
    const search = screen.getByRole('searchbox', { name: 'Tìm bài nghe' });
    expect(search).toHaveAttribute('maxLength', '120');
    expect(mockCatalog).toHaveBeenCalledTimes(1);
    fireEvent.change(search, { target: { value: 'lịch' } });
    act(() => { vi.advanceTimersByTime(200); });
    fireEvent.change(search, { target: { value: ' lịch họp ' } });
    act(() => { vi.advanceTimersByTime(299); });
    expect(mockCatalog).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1); });
    expect(mockCatalog).toHaveBeenCalledTimes(2);
    expect(mockCatalog).toHaveBeenLastCalledWith({ page: 0, q: 'lịch họp' });
  });

  it('hiển thị lỗi tại chỗ, thử lại rồi hiển thị danh sách rỗng', async () => {
    mockCatalog.mockRejectedValueOnce(new ApiError(401, 'Unauthorized', { code: 'UNAUTHORIZED' }))
      .mockResolvedValueOnce({ items: [], total: 0, page: 0, size: 20 });
    const { memoryRouter } = renderPublic('/listening');
    expect(await screen.findByText('Không thể tải danh sách bài nghe')).toBeInTheDocument();
    expect(memoryRouter.state.location.pathname).toBe('/listening');
    fireEvent.click(screen.getByRole('button', { name: 'Thử lại' }));
    expect(await screen.findByText('Không tìm thấy bài nghe')).toBeInTheDocument();
  });

  it('gửi khách về đúng bài sau khi đăng nhập và có thể quay về thư viện', async () => {
    const { container } = renderPublic('/listening/mau-01?nguon=thu-vien');
    const heading = await screen.findByRole('heading', { name: 'Đăng nhập để nghe bài này' });
    expect(heading).toBeInTheDocument();
    expect(within(screen.getByRole('main')).getByRole('link', { name: 'Đăng nhập', exact: true }))
      .toHaveAttribute('href', '/login?redirect=%2Flistening%2Fmau-01%3Fnguon%3Dthu-vien');
    expect(screen.getByRole('link', { name: 'Quay lại thư viện' })).toHaveAttribute('href', '/listening');
    expect(container.querySelector('video, audio, iframe')).toBeNull();
  });

  it('thay mục lịch sử bằng tuyến phát của học viên khi đã đăng nhập', async () => {
    auth.isAuthenticated = true;
    const { memoryRouter } = renderPublic('/listening/mau-01', '/listening');
    expect(await screen.findByRole('heading', { name: 'Trang phát thử nghiệm' })).toBeInTheDocument();
    expect(memoryRouter.state.location.pathname).toBe('/learner/listening/mau-01');
    expect(memoryRouter.state.historyAction).toBe('REPLACE');
  });
});
