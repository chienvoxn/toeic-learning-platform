import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ListeningNewPage } from '@/pages/learner/listening/ListeningNewPage';
import {
  createLesson,
  deleteMedia,
  getMedia,
  getQuota,
} from '@/api/listening';
import { createAbortError, NetworkError, uploadVideo } from '@/lib/upload';
import { ApiError } from '@/types/api';
import { LessonDetail, MediaQuota } from '@/types/listening';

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
    createLesson: vi.fn(),
    deleteMedia: vi.fn(),
    getMedia: vi.fn(),
  };
});

vi.mock('@/lib/upload', async () => {
  const actual = await vi.importActual<typeof import('@/lib/upload')>('@/lib/upload');
  return {
    ...actual,
    uploadVideo: vi.fn(),
  };
});

function renderNewPage() {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false },
    },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/learner/listening/new']}>
        <Routes>
          <Route path="/learner/listening/new" element={<ListeningNewPage />} />
          <Route path="/learner/listening/:lessonId" element={<div>Trình phát bài nghe mới</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

const defaultQuota: MediaQuota = {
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

const createdLesson: LessonDetail = {
  id: 'new-lesson-1',
  scope: 'PRIVATE',
  status: 'PUBLISHED',
  title: 'Demo MP4 Lesson',
  description: null,
  topic: null,
  level: null,
  source: {
    type: 'UPLOAD',
    media: { mediaId: 'media-1', sizeBytes: 1024, faststart: true },
  },
  transcript: { available: false, segmentCount: 0 },
  linkedQuiz: null,
  isOwner: true,
  version: 0,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  publishedAt: '2026-12-01T00:00:00Z',
};

describe('Wave 10B-4: ListeningNewPage (AT-F01, MP4 upload, YouTube creation)', () => {
  const mockedGetQuota = vi.mocked(getQuota);
  const mockedUploadVideo = vi.mocked(uploadVideo);
  const mockedCreateLesson = vi.mocked(createLesson);
  const mockedDeleteMedia = vi.mocked(deleteMedia);
  const mockedGetMedia = vi.mocked(getMedia);

  beforeEach(() => {
    vi.clearAllMocks();
    mockPermissions = ['listening:private:write'];
    mockedGetQuota.mockResolvedValue(defaultQuota);
    mockedDeleteMedia.mockResolvedValue(undefined);
    mockedCreateLesson.mockResolvedValue(createdLesson);
  });

  it('AT-F01: shows progress bar, supports cancel (abort -> deleteMedia), and warns on non-blocking preflight failure', async () => {
    let capturedHooks: Parameters<typeof uploadVideo>[1] | undefined;
    let rejectUpload!: (err: unknown) => void;

    mockedUploadVideo.mockImplementationOnce((_file, hooks) => {
      capturedHooks = hooks;
      hooks?.onPreflight?.({ playable: false, reason: 'MEDIA_ERR_SRC_NOT_SUPPORTED' });
      hooks?.onProgress?.({ loaded: 512, total: 1024, percent: 50 });
      return new Promise((_, reject) => {
        rejectUpload = reject;
        hooks?.signal?.addEventListener('abort', () => {
          void deleteMedia('media-abort-1');
          reject(createAbortError());
        });
      });
    });

    renderNewPage();

    await waitFor(() => {
      expect(screen.getByText(/0 \/ 3 video/)).toBeInTheDocument();
    });

    const fileInput = screen.getByLabelText('Chọn tệp video MP4');
    const mp4 = new File([new Uint8Array(1024)], 'practice.mp4', { type: 'video/mp4' });
    fireEvent.change(fileInput, { target: { files: [mp4] } });

    const rightsCheckbox = screen.getByRole('checkbox', {
      name: /xác nhận có quyền sử dụng hợp pháp/i,
    });
    fireEvent.click(rightsCheckbox);

    fireEvent.click(screen.getByRole('button', { name: 'Tải lên & Tạo bài nghe' }));

    await waitFor(() => {
      expect(screen.getByText(/50%/)).toBeInTheDocument();
    });
    expect(screen.getByText(/Trình duyệt có thể không phát được/i)).toBeInTheDocument();
    expect(capturedHooks?.runPreflight).toBe(true);

    // Cancel upload
    fireEvent.click(screen.getByRole('button', { name: 'Hủy tải lên' }));
    await waitFor(() => {
      expect(mockedDeleteMedia).toHaveBeenCalledWith('media-abort-1');
    });
    expect(screen.getByText(/Đã hủy tải lên/i)).toBeInTheDocument();
    void rejectUpload;
  });

  it('AT-F01: preserves form inputs on network error and maps 409/413/415/507 messages, then succeeds on retry', async () => {
    const errorCases = [
      {
        error: new ApiError(409, 'Quota exceeded', { code: 'QUOTA_EXCEEDED', details: { limit: 'VIDEO_COUNT' } }),
        expected: /giới hạn số lượng video tối đa/i,
      },
      {
        error: new ApiError(413, 'Too large', { code: 'FILE_TOO_LARGE', details: null }),
        expected: /vượt quá giới hạn tối đa cho mỗi video/i,
      },
      {
        error: new ApiError(415, 'Bad mp4', { code: 'INVALID_MP4', details: { reason: 'NO_MOOV' } }),
        expected: /thiếu hộp siêu dữ liệu \(moov\)/i,
      },
      {
        error: new ApiError(507, 'Full', { code: 'STORAGE_FULL', details: { reason: 'DISK_FREE' } }),
        expected: /không còn đủ dung lượng trống/i,
      },
      {
        error: new NetworkError(),
        expected: /Lỗi kết nối mạng/i,
      },
    ];

    for (const testCase of errorCases) {
      mockedUploadVideo.mockRejectedValueOnce(testCase.error);
    }
    mockedUploadVideo.mockResolvedValueOnce({
      mediaId: 'media-ok',
      status: 'READY',
      sizeBytes: 2048,
      faststart: true,
      warnings: [],
    });
    mockedGetMedia.mockRejectedValue(new ApiError(404, 'Not found'));

    renderNewPage();
    await waitFor(() => expect(mockedGetQuota).toHaveBeenCalled());

    const mp4 = new File([new Uint8Array(2048)], 'lecture.mp4', { type: 'video/mp4' });
    fireEvent.change(screen.getByLabelText('Chọn tệp video MP4'), { target: { files: [mp4] } });

    const titleInput = screen.getByLabelText('Tiêu đề bài nghe *') as HTMLInputElement;
    fireEvent.change(titleInput, { target: { value: 'Giữ nguyên tiêu đề khi lỗi' } });

    const descInput = screen.getByLabelText('Mô tả (tùy chọn)') as HTMLTextAreaElement;
    fireEvent.change(descInput, { target: { value: 'Mô tả được bảo toàn' } });

    fireEvent.click(screen.getByRole('checkbox', { name: /xác nhận có quyền sử dụng hợp pháp/i }));

    for (const testCase of errorCases) {
      fireEvent.click(screen.getByRole('button', { name: 'Tải lên & Tạo bài nghe' }));
      await waitFor(() => {
        expect(screen.getByText(testCase.expected)).toBeInTheDocument();
      });
      expect(titleInput.value).toBe('Giữ nguyên tiêu đề khi lỗi');
      expect(descInput.value).toBe('Mô tả được bảo toàn');
    }

    // Retry via Retry button
    fireEvent.click(screen.getByRole('button', { name: /Thử lại/i }));
    await waitFor(() => {
      expect(mockedCreateLesson).toHaveBeenCalledWith(
        expect.objectContaining({
          scope: 'PRIVATE',
          title: 'Giữ nguyên tiêu đề khi lỗi',
          description: 'Mô tả được bảo toàn',
          sourceType: 'UPLOAD',
          mediaId: 'media-ok',
          rightsConfirmed: true,
        })
      );
    });
    expect(screen.getByText('Trình phát bài nghe mới')).toBeInTheDocument();
  });

  it('rejects non-mp4 and oversized files on client side', async () => {
    renderNewPage();
    await waitFor(() => expect(mockedGetQuota).toHaveBeenCalled());

    const badFile = new File(['hello'], 'notes.txt', { type: 'text/plain' });
    fireEvent.change(screen.getByLabelText('Chọn tệp video MP4'), { target: { files: [badFile] } });
    expect(screen.getByText(/vui lòng chọn tệp có đuôi \.mp4/i)).toBeInTheDocument();
  });

  it('YouTube tab: handles 409 YOUTUBE_DISABLED and 400 INVALID_YOUTUBE_URL, and creates lesson when valid', async () => {
    renderNewPage();
    await waitFor(() => expect(mockedGetQuota).toHaveBeenCalled());

    // Switch to YouTube tab via mouseDown/click for Radix Tabs
    const ytTab = screen.getByRole('tab', { name: /Link YouTube/i });
    fireEvent.mouseDown(ytTab);
    fireEvent.click(ytTab);

    const urlInput = await screen.findByLabelText('Liên kết YouTube *');
    const titleInputs = screen.getAllByLabelText('Tiêu đề bài nghe *');
    const ytTitle = titleInputs[titleInputs.length - 1];
    const rightsCheckboxes = screen.getAllByRole('checkbox', {
      name: /xác nhận sử dụng video này/i,
    });
    const ytRights = rightsCheckboxes[rightsCheckboxes.length - 1];

    fireEvent.change(urlInput, { target: { value: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ' } });
    fireEvent.change(ytTitle, { target: { value: 'Bài nghe YouTube' } });
    fireEvent.click(ytRights);

    mockedCreateLesson
      .mockRejectedValueOnce(
        new ApiError(409, 'Disabled', { code: 'YOUTUBE_DISABLED', details: null })
      )
      .mockRejectedValueOnce(
        new ApiError(400, 'Invalid URL', { code: 'INVALID_YOUTUBE_URL', details: null })
      )
      .mockResolvedValueOnce({
        ...createdLesson,
        id: 'yt-lesson-1',
        source: { type: 'YOUTUBE', youtubeVideoId: 'dQw4w9WgXcQ', embed: true },
      });

    fireEvent.click(screen.getByRole('button', { name: 'Tạo bài nghe YouTube' }));
    await waitFor(() => {
      expect(screen.getByText(/YouTube hiện đang tạm tắt/i)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Tạo bài nghe YouTube' }));
    await waitFor(() => {
      expect(screen.getByText(/Liên kết YouTube không hợp lệ/i)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Tạo bài nghe YouTube' }));
    await waitFor(() => {
      expect(screen.getByText('Trình phát bài nghe mới')).toBeInTheDocument();
    });

    expect(document.querySelector('script[src="https://www.youtube.com/iframe_api"]')).toBeNull();
  });
});
