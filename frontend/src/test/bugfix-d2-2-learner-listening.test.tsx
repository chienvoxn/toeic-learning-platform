import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  getLesson,
  getProgress,
  getQuota,
  getTranscript,
  listCatalog,
  listMyLessons,
  listMyProgress,
  listNotes,
  startLessonPlayback,
} from '@/api/listening';
import { StudioPublishActions } from '@/features/listening/studio/StudioPublishActions';
import { ListeningLibraryPage } from '@/pages/learner/listening/ListeningLibraryPage';
import { ListeningPlayerPage } from '@/pages/learner/listening/ListeningPlayerPage';
import { ApiError } from '@/types/api';
import type { CatalogEntry, LessonDetail, MediaQuota } from '@/types/listening';

const authState = vi.hoisted(() => ({
  isAuthenticated: true,
  permissions: ['listening:private:write'] as string[],
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: authState.isAuthenticated
      ? {
          userId: 'user-learner-1',
          email: 'learner@toeic.vn',
          displayName: 'Learner One',
          role: 'LEARNER',
          roles: ['LEARNER'],
        }
      : null,
    roles: authState.isAuthenticated ? ['LEARNER'] : [],
    permissions: authState.permissions,
    isAuthenticated: authState.isAuthenticated,
    isLoading: false,
    hasRole: (role: string) => authState.isAuthenticated && role === 'LEARNER',
    hasPermission: (perm: string) => authState.permissions.includes(perm),
    logout: vi.fn(),
    login: vi.fn(),
    refreshRbac: vi.fn(),
  }),
}));

vi.mock('@/api/listening', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/listening')>()),
  listCatalog: vi.fn(),
  listMyLessons: vi.fn(),
  listMyProgress: vi.fn(),
  getQuota: vi.fn(),
  getLesson: vi.fn(),
  getTranscript: vi.fn(),
  getProgress: vi.fn(),
  listNotes: vi.fn(),
  startLessonPlayback: vi.fn(),
}));

const sampleCatalogEntry: CatalogEntry = {
  id: 'cat-lesson-1',
  title: 'Hội thoại sân bay TOEIC',
  description: 'Bài nghe công khai do giảng viên xuất bản',
  topic: 'TRAVEL',
  level: 'INTERMEDIATE',
  source: { type: 'YOUTUBE' },
  publishedAt: '2026-12-03T00:00:00Z',
  hasTranscript: true,
  hasLinkedQuiz: false,
};

const samplePrivateLesson: LessonDetail = {
  id: 'priv-lesson-1',
  scope: 'PRIVATE',
  status: 'PUBLISHED',
  title: 'Video luyện tập cá nhân',
  description: 'Chỉ mình tôi xem',
  topic: 'DAILY_LIFE',
  level: 'BEGINNER',
  source: {
    type: 'YOUTUBE',
    youtubeVideoId: 'dQw4w9WgXcQ',
    embed: false,
    reason: null,
  },
  transcript: { available: false, segmentCount: 0 },
  linkedQuiz: null,
  isOwner: true,
  version: 1,
  createdAt: '2026-12-03T00:00:00Z',
  updatedAt: '2026-12-03T00:00:00Z',
  publishedAt: '2026-12-03T00:00:00Z',
};

const sampleQuota: MediaQuota = {
  tier: 'LEARNER',
  limits: {
    maxVideos: 3,
    maxFileBytes: 104_857_600,
    maxTotalBytes: 314_572_800,
  },
  usage: {
    videoCount: 0,
    usedBytes: 0,
  },
};

function renderWithQuery(initialEntry: string) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/learner/listening" element={<ListeningLibraryPage />} />
          <Route path="/learner/listening/:lessonId" element={<ListeningPlayerPage />} />
          <Route path="/learner/listening/new" element={<div>Trang thêm video</div>} />
          <Route path="/learner/listening/stats" element={<div>Trang thống kê</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('BUGFIX-D2-2 & D2-3A: Learner listening catalog tab & access boundaries', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    authState.isAuthenticated = true;
    authState.permissions = ['listening:private:write'];

    vi.mocked(listCatalog).mockResolvedValue({
      items: [sampleCatalogEntry],
      total: 1,
      page: 0,
      size: 20,
    });
    vi.mocked(listMyLessons).mockResolvedValue({
      items: [samplePrivateLesson],
      total: 1,
      page: 0,
      size: 20,
    });
    vi.mocked(listMyProgress).mockResolvedValue({
      items: [],
      total: 0,
      page: 0,
      size: 20,
    });
    vi.mocked(getQuota).mockResolvedValue(sampleQuota);
  });

  it('defaults to "Thư viện bài nghe" tab, calls listCatalog, does not call listMyLessons, and links cards to /learner/listening/:id', async () => {
    authState.permissions = [];
    renderWithQuery('/learner/listening');

    const catalogTab = screen.getByRole('tab', { name: 'Thư viện bài nghe' });
    const mineTab = screen.getByRole('tab', { name: 'Video của tôi' });
    expect(catalogTab).toHaveAttribute('aria-selected', 'true');
    expect(mineTab).toHaveAttribute('aria-selected', 'false');

    expect(await screen.findByText('Hội thoại sân bay TOEIC')).toBeInTheDocument();
    expect(listCatalog).toHaveBeenCalledTimes(1);
    expect(listMyLessons).not.toHaveBeenCalled();

    // Cảnh báo thiếu quyền listening:private:write không hiển thị ở tab thư viện chung
    expect(screen.queryByText(/Cần làm mới phiên đăng nhập/i)).toBeNull();

    expect(screen.getByRole('link', { name: 'Xem bài nghe Hội thoại sân bay TOEIC' })).toHaveAttribute(
      'href',
      '/learner/listening/cat-lesson-1'
    );
  });

  it('shows exact empty state copy on catalog tab when no published lessons exist', async () => {
    vi.mocked(listCatalog).mockResolvedValueOnce({
      items: [],
      total: 0,
      page: 0,
      size: 20,
    });

    renderWithQuery('/learner/listening');

    expect(await screen.findByText('Chưa có bài nghe nào được xuất bản.')).toBeInTheDocument();
  });

  it('falls back to catalog tab when ?tab= has an unknown value', async () => {
    renderWithQuery('/learner/listening?tab=invalid');

    expect(screen.getByRole('tab', { name: 'Thư viện bài nghe' })).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findByText('Hội thoại sân bay TOEIC')).toBeInTheDocument();
    expect(listCatalog).toHaveBeenCalledTimes(1);
    expect(listMyLessons).not.toHaveBeenCalled();
  });

  it('opens "Video của tôi" on ?tab=mine, calls listMyLessons({ scope: "PRIVATE" }), and clarifies private scope (D2-3 A)', async () => {
    authState.permissions = [];
    renderWithQuery('/learner/listening?tab=mine');

    expect(screen.getByRole('tab', { name: 'Video của tôi' })).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findByText('Video luyện tập cá nhân')).toBeInTheDocument();
    expect(listMyLessons).toHaveBeenCalledWith({ scope: 'PRIVATE', page: 0 });
    expect(
      screen.getAllByText('Video cá nhân, chỉ mình bạn xem được. Không được xuất bản cho người khác.').length
    ).toBeGreaterThanOrEqual(1);
    expect(screen.getByRole('link', { name: 'Thêm video cá nhân' })).toHaveAttribute(
      'href',
      '/learner/listening/new'
    );
    expect(screen.getByText(/Cần làm mới phiên đăng nhập để tạo bài nghe/i)).toBeInTheDocument();
  });

  it('supports keyboard ArrowRight / ArrowLeft switching between tabs', async () => {
    renderWithQuery('/learner/listening');
    const catalogTab = screen.getByRole('tab', { name: 'Thư viện bài nghe' });
    const mineTab = screen.getByRole('tab', { name: 'Video của tôi' });

    catalogTab.focus();
    fireEvent.keyDown(catalogTab, { key: 'ArrowRight' });

    await waitFor(() => {
      expect(mineTab).toHaveAttribute('aria-selected', 'true');
    });
    expect(listMyLessons).toHaveBeenCalledWith({ scope: 'PRIVATE', page: 0 });

    fireEvent.keyDown(mineTab, { key: 'ArrowLeft' });
    await waitFor(() => {
      expect(catalogTab).toHaveAttribute('aria-selected', 'true');
    });
  });

  it('does not render owner edit/delete/transcript-edit actions in ListeningPlayerPage for CATALOG lesson with isOwner=false', async () => {
    vi.mocked(getLesson).mockResolvedValue({
      id: 'cat-lesson-1',
      scope: 'CATALOG',
      status: 'PUBLISHED',
      title: 'Bài nghe chung của giảng viên',
      description: 'Nội dung học tập chung',
      topic: 'BUSINESS',
      level: 'INTERMEDIATE',
      source: {
        type: 'YOUTUBE',
        youtubeVideoId: 'dQw4w9WgXcQ',
        embed: false,
        reason: null,
      },
      transcript: { available: true, segmentCount: 1 },
      linkedQuiz: null,
      isOwner: false,
      version: 1,
      createdAt: '2026-12-03T00:00:00Z',
      updatedAt: '2026-12-03T00:00:00Z',
      publishedAt: '2026-12-03T00:00:00Z',
    });
    vi.mocked(getTranscript).mockResolvedValue({
      version: 1,
      segments: [{ startMs: 0, endMs: 3000, text: 'Welcome to the meeting.' }],
    });
    vi.mocked(getProgress).mockRejectedValue(
      new ApiError(404, 'Not found', { code: 'NOT_FOUND', details: null })
    );
    vi.mocked(listNotes).mockResolvedValue([]);
    vi.mocked(startLessonPlayback).mockResolvedValue({
      sourceType: 'YOUTUBE',
      youtube: {
        videoId: 'dQw4w9WgXcQ',
        embed: false,
        watchUrl: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
      },
    });

    renderWithQuery('/learner/listening/cat-lesson-1');

    expect(await screen.findByRole('heading', { name: 'Bài nghe chung của giảng viên' })).toBeInTheDocument();
    expect(await screen.findByText('Welcome to the meeting.')).toBeInTheDocument();

    expect(screen.queryByRole('button', { name: /Sửa transcript/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /Thêm transcript/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /Xóa/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /Thay nguồn/i })).toBeNull();
  });

  it('links StudioPublishActions "Mở thư viện bài nghe" to /learner/listening?tab=catalog when authenticated and /listening when unauthenticated', () => {
    const props = {
      title: 'Bài mẫu',
      draft: false,
      dirty: false,
      ready: true,
      disabled: false,
      busy: false,
      published: true,
      confirmOpen: false,
      onPreview: vi.fn(),
      onOpenConfirm: vi.fn(),
      onCloseConfirm: vi.fn(),
      onPublish: vi.fn(),
    };

    const { rerender } = render(
      <MemoryRouter>
        <StudioPublishActions {...props} />
      </MemoryRouter>
    );
    expect(screen.getByRole('link', { name: 'Mở thư viện bài nghe' })).toHaveAttribute(
      'href',
      '/learner/listening?tab=catalog'
    );

    authState.isAuthenticated = false;
    rerender(
      <MemoryRouter>
        <StudioPublishActions {...props} />
      </MemoryRouter>
    );
    expect(screen.getByRole('link', { name: 'Mở thư viện bài nghe' })).toHaveAttribute(
      'href',
      '/listening'
    );
  });
});
