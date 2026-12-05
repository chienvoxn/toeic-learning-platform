import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningLibraryPage } from '@/pages/learner/listening/ListeningLibraryPage';
import {
  deleteLesson,
  getQuota,
  listMyLessons,
  listMyProgress,
} from '@/api/listening';
import { ApiError } from '@/types/api';
import { LessonDetail, ListeningProgress, MediaQuota } from '@/types/listening';

let mockPermissions: string[] = ['listening:private:write'];

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'user-learner-1',
      email: 'learner@toeic.vn',
      displayName: 'Learner One',
      role: 'LEARNER',
      roles: ['LEARNER'],
    },
    roles: ['LEARNER'],
    permissions: mockPermissions,
    isAuthenticated: true,
    isLoading: false,
    hasRole: (role: string) => role === 'LEARNER',
    hasPermission: (perm: string) => mockPermissions.includes(perm),
    logout: vi.fn(),
    login: vi.fn(),
    refreshRbac: vi.fn(),
  }),
}));

vi.mock('@/api/listening', async () => {
  const actual = await vi.importActual<typeof import('@/api/listening')>('@/api/listening');
  return {
    ...actual,
    getQuota: vi.fn(),
    listMyLessons: vi.fn(),
    listMyProgress: vi.fn(),
    deleteLesson: vi.fn(),
  };
});

function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
}

function renderLibrary() {
  const queryClient = createQueryClient();
  return {
    queryClient,
    ...render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/learner/listening?tab=mine']}>
          <Routes>
            <Route path="/learner/listening" element={<ListeningLibraryPage />} />
            <Route path="/learner/listening/new" element={<div>Trang thêm bài</div>} />
            <Route path="/learner/listening/:lessonId" element={<div>Trang phát bài</div>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    ),
  };
}

const sampleQuota: MediaQuota = {
  tier: 'LEARNER',
  limits: {
    maxVideos: 3,
    maxFileBytes: 104_857_600,
    maxTotalBytes: 314_572_800,
  },
  usage: {
    videoCount: 1,
    usedBytes: 52_428_800,
  },
};

const sampleLessons: LessonDetail[] = [
  {
    id: 'lesson-mp4-1',
    scope: 'PRIVATE',
    status: 'PUBLISHED',
    title: 'Hội thoại văn phòng Part 3',
    description: 'Luyện nghe hội thoại ngắn',
    topic: 'OFFICE',
    level: 'INTERMEDIATE',
    source: {
      type: 'UPLOAD',
      media: { mediaId: 'media-1', sizeBytes: 52_428_800, faststart: true },
    },
    transcript: { available: true, segmentCount: 12 },
    linkedQuiz: null,
    isOwner: true,
    version: 1,
    createdAt: '2026-12-01T00:00:00Z',
    updatedAt: '2026-12-01T02:00:00Z',
    publishedAt: '2026-12-01T00:00:00Z',
  },
  {
    id: 'lesson-yt-1',
    scope: 'PRIVATE',
    status: 'PUBLISHED',
    title: 'Bài giảng YouTube TOEIC',
    description: null,
    topic: 'BUSINESS',
    level: 'BEGINNER',
    source: {
      type: 'YOUTUBE',
      youtubeVideoId: 'dQw4w9WgXcQ',
      embed: true,
      reason: null,
    },
    transcript: { available: false, segmentCount: 0 },
    linkedQuiz: null,
    isOwner: true,
    version: 0,
    createdAt: '2026-12-01T01:00:00Z',
    updatedAt: '2026-12-01T03:00:00Z',
    publishedAt: '2026-12-01T01:00:00Z',
  },
];

const sampleProgress: ListeningProgress[] = [
  {
    lessonId: 'lesson-mp4-1',
    lastPositionMs: 45_000,
    maxPositionMs: 90_000,
    completed: false,
    playbackRate: 1.25,
    updatedAt: '2026-12-01T02:30:00Z',
  },
];

describe('Wave 10B-4: ListeningLibraryPage (AT-F02, quota, progress merge, delete, permission)', () => {
  const mockedGetQuota = vi.mocked(getQuota);
  const mockedListMyLessons = vi.mocked(listMyLessons);
  const mockedListMyProgress = vi.mocked(listMyProgress);
  const mockedDeleteLesson = vi.mocked(deleteLesson);

  beforeEach(() => {
    vi.clearAllMocks();
    mockPermissions = ['listening:private:write'];
    mockedGetQuota.mockResolvedValue(sampleQuota);
    mockedListMyLessons.mockResolvedValue({
      items: sampleLessons,
      total: 2,
      page: 0,
      size: 20,
    });
    mockedListMyProgress.mockResolvedValue({
      items: sampleProgress,
      total: 1,
      page: 0,
      size: 20,
    });
    mockedDeleteLesson.mockResolvedValue(undefined);
  });

  it('AT-F02: renders Loading skeleton, then Success with quota, source badges, merged progress, and never loads YouTube iframe_api', async () => {
    let resolveLessons!: (value: Awaited<ReturnType<typeof listMyLessons>>) => void;
    mockedListMyLessons.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveLessons = resolve;
        })
    );

    renderLibrary();

    expect(screen.getByLabelText('Đang tải danh sách bài nghe')).toBeInTheDocument();
    expect(document.querySelector('script[src="https://www.youtube.com/iframe_api"]')).toBeNull();

    resolveLessons({
      items: sampleLessons,
      total: 2,
      page: 0,
      size: 20,
    });

    await waitFor(() => {
      expect(screen.getByText('Hội thoại văn phòng Part 3')).toBeInTheDocument();
    });

    expect(screen.getByText('Bài giảng YouTube TOEIC')).toBeInTheDocument();
    expect(screen.getByText('1 / 3 video')).toBeInTheDocument();
    expect(screen.getByText(/Video YouTube không tính dung lượng/)).toBeInTheDocument();
    expect(screen.getByText('MP4 cá nhân')).toBeInTheDocument();
    expect(screen.getByText('YouTube')).toBeInTheDocument();
    expect(screen.getByText('Dừng ở 00:45')).toBeInTheDocument();
    expect(screen.getByText('Nghe tiếp')).toBeInTheDocument();
    expect(screen.getByText('Chưa nghe')).toBeInTheDocument();
    expect(document.querySelector('script[src="https://www.youtube.com/iframe_api"]')).toBeNull();
  });

  it('AT-F02: renders Error state with retry button and recovers on retry', async () => {
    mockedListMyLessons
      .mockRejectedValueOnce(
        new ApiError(503, 'Service unavailable', { code: 'DEPENDENCY_UNAVAILABLE', details: null })
      )
      .mockResolvedValueOnce({
        items: sampleLessons,
        total: 2,
        page: 0,
        size: 20,
      });

    renderLibrary();

    await waitFor(() => {
      expect(screen.getByText('Không thể tải danh sách bài nghe')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Thử lại/i }));

    await waitFor(() => {
      expect(screen.getByText('Hội thoại văn phòng Part 3')).toBeInTheDocument();
    });
  });

  it('AT-F02: renders Empty state with CTA to add first video', async () => {
    mockedListMyLessons.mockResolvedValueOnce({
      items: [],
      total: 0,
      page: 0,
      size: 20,
    });

    renderLibrary();

    await waitFor(() => {
      expect(screen.getByText('Chưa có bài nghe cá nhân nào')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Thêm video cá nhân' }));
    expect(screen.getByText('Trang thêm bài')).toBeInTheDocument();
  });

  it('shows re-login guidance when listening:private:write permission is missing in AuthContext', async () => {
    mockPermissions = ['learner'];

    renderLibrary();

    await waitFor(() => {
      expect(screen.getByText(/ĐĂNG NHẬP LẠI/i)).toBeInTheDocument();
    });
  });

  it('opens confirmation Dialog before deleting lesson and invalidates lessons and quota queries', async () => {
    const { queryClient } = renderLibrary();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');

    await waitFor(() => {
      expect(screen.getByText('Hội thoại văn phòng Part 3')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Xóa bài nghe Hội thoại văn phòng Part 3' }));

    expect(screen.getByText('Xác nhận xóa bài nghe')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Xóa bài nghe' }));

    await waitFor(() => {
      expect(mockedDeleteLesson).toHaveBeenCalledWith('lesson-mp4-1');
    });

    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['listening', 'lessons'] });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['listening', 'quota'] });
  });

  it('supports pagination across pages', async () => {
    mockedListMyLessons.mockResolvedValue({
      items: sampleLessons,
      total: 25,
      page: 0,
      size: 20,
    });

    renderLibrary();

    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Trang sau' })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Trang sau' }));

    await waitFor(() => {
      expect(mockedListMyLessons).toHaveBeenCalledWith({ scope: 'PRIVATE', page: 1 });
    });
  });
});
