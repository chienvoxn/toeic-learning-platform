
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as listening from '@/api/listening';
import { playbackRegistry } from '@/features/listening/playbackSession';
import { apiRequest } from '@/lib/api-client';
import { TeacherListeningEditorPage } from '@/pages/teacher/listening/TeacherListeningEditorPage';
import { ApiError } from '@/types/api';
import type { CatalogLessonDetail, LessonDetail, MediaQuota, TranscriptSegment } from '@/types/listening';
import type { OwnedQuiz } from '@/types/quiz';

const auth = vi.hoisted(() => ({ allowed: true }));
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'teacher' },
    hasPermission: (permission: string) => auth.allowed && permission === 'content:write',
    isLoading: false,
  }),
}));
vi.mock('@/lib/api-client', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/lib/api-client')>(),
  apiRequest: vi.fn(),
  getAuthToken: () => null,
}));
vi.mock('@/api/listening', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/listening')>(),
  getLesson: vi.fn(), createLesson: vi.fn(), updateLesson: vi.fn(),
  getQuota: vi.fn(), reserveUpload: vi.fn(), deleteMedia: vi.fn(),
  listMyCatalogLessons: vi.fn(), getTranscript: vi.fn(), putTranscript: vi.fn(),
  publishLesson: vi.fn(), startLessonPlayback: vi.fn(), clearMediaPlayback: vi.fn(),
  getProgress: vi.fn(), putProgress: vi.fn(), listNotes: vi.fn(),
}));

const api = vi.mocked(listening);
const quizzes = vi.mocked(apiRequest);
const id = '41111111-1111-4111-8111-111111111111';
const mediaId = '42222222-2222-4222-8222-222222222222';
const quizId = '43333333-3333-4333-8333-333333333333';
const videoId = 'AbCdEFgH123';
const list = '/teacher/listening';
const edit = `${list}/${id}/edit`;
const draft: CatalogLessonDetail = {
  id, scope: 'CATALOG', isOwner: true, status: 'DRAFT', version: 3,
  title: 'Cuộc họp mẫu', description: null, topic: 'OFFICE', level: 'BEGINNER',
  source: { type: 'YOUTUBE', youtubeVideoId: videoId, embed: false },
  transcript: { available: false, segmentCount: 0 }, linkedQuiz: null,
  createdAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-01T00:00:00Z', publishedAt: null,
};
const mp4: CatalogLessonDetail = { ...draft, source: { type: 'UPLOAD', media: { mediaId, sizeBytes: 8, faststart: true } } };
const quota: MediaQuota = {
  tier: 'TEACHER', limits: { maxVideos: 10, maxFileBytes: 1024, maxTotalBytes: 10240 },
  usage: { videoCount: 0, usedBytes: 0 },
};
const linkedQuiz = { quizId, title: 'Họp dự án', part: 3 };
const ownedQuiz: OwnedQuiz = {
  id: quizId, title: linkedQuiz.title, part: 3, premium: false, count: 5, status: 'PUBLISHED', version: 0,
};
const segments: TranscriptSegment[] = [{ startMs: 1000, endMs: 2500, text: 'Nội dung nghe' }];
const srt = '1\n00:00:01,000 --> 00:00:02,500\nNội dung nghe';

function detail(value: CatalogLessonDetail): LessonDetail {
  // Catalog detail returns a quiz object even though the shared PRIVATE type expects a string.
  return value as unknown as LessonDetail;
}

function requestError(status: number, code: string, details?: Record<string, unknown>) {
  return new ApiError(status, code, { code, details });
}

function mount(path = edit) {
  const router = createMemoryRouter([
    { path: list, element: <h1>Danh sách bài nghe</h1> },
    { path: `${list}/new`, element: <TeacherListeningEditorPage /> },
    { path: `${list}/:id/edit`, element: <TeacherListeningEditorPage /> },
  ], { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return router;
}

const titleInput = () => screen.getByRole('textbox', { name: 'Tiêu đề bài nghe' });
const change = (input: HTMLElement, value: string) => fireEvent.change(input, { target: { value } });
const click = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
const heading = () => screen.findByRole('heading', { name: 'Chỉnh sửa bài nghe' });
const youtubeTab = () => fireEvent.mouseDown(screen.getByRole('tab', { name: 'Liên kết YouTube' }), { button: 0, ctrlKey: false });
const youtubeInput = () => screen.getByRole('textbox', { name: 'Địa chỉ video YouTube' });

async function confirmPublish() {
  click('Xuất bản');
  const dialog = await screen.findByRole('dialog', { name: 'Xác nhận xuất bản bài nghe' });
  expect(api.publishLesson).not.toHaveBeenCalled();
  fireEvent.click(within(dialog).getByRole('button', { name: 'Xuất bản bài nghe' }));
}

beforeEach(() => {
  vi.resetAllMocks();
  auth.allowed = true;
  api.getLesson.mockResolvedValue(detail(draft));
  api.getQuota.mockResolvedValue(quota);
  api.listMyCatalogLessons.mockResolvedValue({ items: [], total: 0, page: 0, size: 20 });
  api.getTranscript.mockResolvedValue({ version: draft.version, segments });
  api.clearMediaPlayback.mockResolvedValue(undefined);
  quizzes.mockResolvedValue([ownedQuiz]);
});

afterEach(async () => {
  cleanup();
  await playbackRegistry.stopAll();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('Tạo bản nháp cho thư viện', () => {
  it('đặt chỗ, tải tệp bằng PUT và thay thế tuyến tạo bằng tuyến chỉnh sửa', async () => {
    const send = vi.fn();
    const open = vi.fn();
    class Xhr {
      open = open;
      setRequestHeader = vi.fn();
      upload = {};
      status = 200;
      responseText = JSON.stringify({ mediaId, status: 'READY', sizeBytes: 8, faststart: true, warnings: [] });
      onload?: () => void;
      send(file: File) {
        send(file);
        this.onload?.();
      }
    }
    vi.stubGlobal('XMLHttpRequest', Xhr);
    api.reserveUpload.mockResolvedValue({
      mediaId, status: 'RESERVED', uploadUrl: '/upload/mp4', maxBytes: 1024, expiresAt: '2026-12-01T00:05:00Z',
      quota: { tier: 'TEACHER', videoCount: 1, usedBytes: 8, ...quota.limits },
    });
    api.createLesson.mockResolvedValue(detail(mp4));
    api.getLesson.mockResolvedValue(detail(mp4));
    const router = mount(`${list}/new`);
    const file = new File(['test mp4'], 'clip.mp4', { type: 'video/mp4' });
    fireEvent.click(screen.getByRole('checkbox', { name: /Kiểm tra khả năng phát/ }));
    fireEvent.change(screen.getByLabelText('Chọn tệp video MP4'), { target: { files: [file] } });
    click('Tải video lên');
    await waitFor(() => expect(send).toHaveBeenCalledWith(file));
    expect(open).toHaveBeenCalledWith('PUT', '/upload/mp4', true);
    expect(api.reserveUpload).toHaveBeenCalledWith({ fileName: 'clip.mp4', sizeBytes: 8, contentType: 'video/mp4' });
    change(titleInput(), 'Cuộc họp');
    fireEvent.click(screen.getByRole('checkbox', { name: /Tôi xác nhận/ }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Lưu nháp' })).toBeEnabled());
    click('Lưu nháp');
    await heading();
    expect(api.createLesson).toHaveBeenCalledWith({
      title: 'Cuộc họp', description: null, topic: null, level: null, mediaId,
      scope: 'CATALOG', sourceType: 'UPLOAD', rightsConfirmed: true,
    });
    expect(router.state.location.pathname).toBe(edit);
    expect(router.state.historyAction).toBe('REPLACE');
    expect(api.deleteMedia).not.toHaveBeenCalledWith(mediaId);
  });

  it.each([
    ['INVALID_YOUTUBE_URL', /Liên kết YouTube không hợp lệ/],
    ['YOUTUBE_DISABLED', /YouTube hiện đang tạm tắt/],
  ] as const)('dịch mã %s và giữ liên kết để thử lại', async (code, message) => {
    api.createLesson.mockRejectedValueOnce(requestError(400, code)).mockResolvedValueOnce(detail(draft));
    mount(`${list}/new`);
    youtubeTab();
    change(titleInput(), 'Hội thoại');
    fireEvent.click(screen.getByRole('checkbox', { name: /Tôi xác nhận/ }));
    const url = `https://youtu.be/${videoId}`;
    change(youtubeInput(), url);
    click('Lưu nháp');
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(youtubeInput()).toHaveValue(url);
    click('Lưu nháp');
    await heading();
    expect(api.createLesson).toHaveBeenLastCalledWith(expect.objectContaining({
      scope: 'CATALOG', sourceType: 'YOUTUBE', youtubeUrl: url, rightsConfirmed: true,
    }));
    expect(youtubeInput()).toHaveValue('');
  });

  it('kiểm tra tiêu đề và quyền sử dụng trước khi gọi API', async () => {
    mount(`${list}/new`);
    click('Lưu nháp');
    expect(await screen.findByText('Vui lòng nhập tiêu đề bài nghe.')).toBeInTheDocument();
    expect(await screen.findByText('Bạn cần xác nhận quyền sử dụng nội dung.')).toBeInTheDocument();
    change(titleInput(), 'a'.repeat(161));
    click('Lưu nháp');
    expect(await screen.findByText('Tiêu đề tối đa 160 ký tự.')).toBeInTheDocument();
    expect(api.createLesson).not.toHaveBeenCalled();
  });

  it('giải thích lỗi thiếu quyền soạn nội dung', async () => {
    api.createLesson.mockRejectedValueOnce(requestError(403, 'FORBIDDEN'));
    mount(`${list}/new`);
    youtubeTab();
    change(youtubeInput(), `https://youtu.be/${videoId}`);
    change(titleInput(), 'Hội thoại');
    fireEvent.click(screen.getByRole('checkbox', { name: /Tôi xác nhận/ }));
    click('Lưu nháp');
    expect(await screen.findByText(/content:write.*đăng nhập lại/)).toBeInTheDocument();
  });
});

describe('Chỉnh sửa bài nghe', () => {
  it('lọc quiz của chính giảng viên, lưu liên kết và gỡ bằng null', async () => {
    quizzes.mockResolvedValue([
      ownedQuiz,
      { ...ownedQuiz, id: 'phan-5', title: 'Phần đọc mẫu', part: 5 },
      { ...ownedQuiz, id: 'chua-xuat-ban', title: 'Quiz chưa xuất bản', status: 'DRAFT' },
    ]);
    api.updateLesson.mockResolvedValueOnce(detail({ ...draft, linkedQuiz, version: 4 }))
      .mockResolvedValueOnce(detail({ ...draft, version: 5 }));
    mount();
    const option = await screen.findByRole('option', { name: 'Họp dự án · Phần 3' });
    expect(quizzes).toHaveBeenCalledWith('/ms/v1/contents/quizzes/mine');
    expect(screen.queryByRole('option', { name: /Phần đọc mẫu|Quiz chưa xuất bản/ })).toBeNull();
    const select = screen.getByRole('combobox', { name: 'Quiz liên kết' });
    change(select, (option as HTMLOptionElement).value);
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    expect(api.updateLesson).toHaveBeenNthCalledWith(1, id, expect.objectContaining({ linkedQuizId: quizId, version: 3 }));
    change(select, '');
    click('Lưu thông tin');
    await waitFor(() => expect(api.updateLesson).toHaveBeenNthCalledWith(2, id,
      expect.objectContaining({ linkedQuizId: null, version: 4 })));
  });

  it('báo khi phản hồi ẩn quiz từng liên kết và gửi null để gỡ', async () => {
    api.getLesson.mockResolvedValueOnce(detail({ ...draft, linkedQuiz }));
    api.updateLesson.mockResolvedValueOnce(detail({ ...draft, version: 4, title: 'Tiêu đề mới' }))
      .mockResolvedValueOnce(detail({ ...draft, version: 5, title: 'Tiêu đề mới' }));
    mount();
    await heading();
    change(titleInput(), 'Tiêu đề mới');
    click('Lưu thông tin');
    expect(await screen.findByText('Quiz liên kết không còn khả dụng')).toBeInTheDocument();
    click('Gỡ liên kết');
    click('Lưu thông tin');
    await waitFor(() => expect(api.updateLesson).toHaveBeenLastCalledWith(id,
      expect.objectContaining({ version: 4, linkedQuizId: null })));
  });

  it('đổi nguồn của bản nháp từ MP4 sang YouTube', async () => {
    api.getLesson.mockResolvedValue(detail(mp4));
    api.updateLesson.mockResolvedValue(detail({ ...draft, version: 4 }));
    mount();
    await heading();
    youtubeTab();
    const url = `https://www.youtube.com/watch?v=${videoId}`;
    change(youtubeInput(), url);
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    expect(api.updateLesson).toHaveBeenCalledWith(id, {
      title: draft.title, description: null, topic: draft.topic, level: draft.level, version: 3, youtubeUrl: url,
    });
    expect(youtubeInput()).toHaveValue('');
  });

  it('khóa nguồn đã xuất bản và chỉ gửi trường được phép', async () => {
    const published: CatalogLessonDetail = { ...mp4, status: 'PUBLISHED' };
    api.getLesson.mockResolvedValue(detail(published));
    api.updateLesson.mockResolvedValue(detail({ ...published, title: 'Đổi tiêu đề', version: 4 }));
    mount();
    expect(await screen.findByText(/Không thể đổi video của bài đã xuất bản/)).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: 'Tải lên MP4' })).toBeNull();
    change(titleInput(), 'Đổi tiêu đề');
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    expect(api.updateLesson).toHaveBeenCalledWith(id, {
      title: 'Đổi tiêu đề', description: null, topic: draft.topic, level: draft.level, version: 3,
    });
  });

  it.each([
    ['ARCHIVED', 'Bài nghe đã được lưu trữ'],
    ['TAKEN_DOWN', 'Bài đang bị quản trị viên gỡ'],
  ] as const)('hiển thị trạng thái %s chỉ đọc', async (status, message) => {
    const restricted = { ...draft, status, reasonCode: 'COPYRIGHT', note: 'Lý do nội bộ' };
    if (status === 'TAKEN_DOWN') {
      api.getLesson.mockRejectedValueOnce(requestError(404, 'NOT_FOUND'));
      api.listMyCatalogLessons.mockResolvedValueOnce({ items: [restricted], total: 1, page: 0, size: 20 });
    } else {
      api.getLesson.mockResolvedValueOnce(detail(restricted));
    }
    mount();
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(screen.queryByText(/COPYRIGHT|Lý do nội bộ/)).toBeNull();
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Xuất bản' })).toBeNull();
    expect(screen.getByRole('link', { name: 'Quay lại bài nghe' })).toHaveAttribute('href', list);
  });

  it.each([true, false])('hiển thị trang không tìm thấy (404=%s)', async (notFound) => {
    if (notFound) api.getLesson.mockRejectedValueOnce(requestError(404, 'NOT_FOUND'));
    else api.getLesson.mockResolvedValueOnce(detail({ ...draft, status: 'PUBLISHED', isOwner: false }));
    mount();
    expect(await screen.findByRole('heading', { name: 'Không tìm thấy bài nghe' })).toBeInTheDocument();
    expect(screen.queryByRole('textbox')).toBeNull();
  });

  it('giữ dữ liệu khi version cũ cho đến khi người dùng tải lại', async () => {
    api.getLesson.mockResolvedValueOnce(detail(draft))
      .mockResolvedValueOnce(detail({ ...draft, title: 'Bản mới trên máy chủ', version: 7 }));
    api.updateLesson.mockRejectedValueOnce(requestError(409, 'STALE_VERSION'))
      .mockResolvedValueOnce(detail({ ...draft, title: 'Bản sửa sau khi tải lại', version: 8 }));
    mount();
    await heading();
    change(titleInput(), 'Nội dung chưa lưu');
    click('Lưu thông tin');
    expect(await screen.findByText('Bài đã được cập nhật ở nơi khác')).toBeInTheDocument();
    expect(titleInput()).toHaveValue('Nội dung chưa lưu');
    expect(api.getLesson).toHaveBeenCalledTimes(1);
    click('Tải lại bản mới nhất');
    await waitFor(() => expect(titleInput()).toHaveValue('Bản mới trên máy chủ'));
    change(titleInput(), 'Bản sửa sau khi tải lại');
    click('Lưu thông tin');
    await waitFor(() => expect(api.updateLesson).toHaveBeenLastCalledWith(id, expect.objectContaining({ version: 7 })));
  });

  it('kiểm tra transcript và dùng version từ hai phản hồi lưu liên tiếp', async () => {
    api.updateLesson.mockResolvedValueOnce(detail({ ...draft, title: 'Bản mới', version: 4 }))
      .mockResolvedValueOnce(detail({ ...draft, title: 'Bản mới nhất', version: 6 }));
    api.putTranscript.mockResolvedValueOnce({ version: 5, segments });
    mount();
    await heading();
    click('Chỉnh sửa bản chép lời');
    const input = screen.getByRole('textbox', { name: 'Nội dung SRT / VTT' });
    change(input, srt + '\n\n2\n00:00:01,500 --> 00:00:03,000\nChồng lấn');
    expect(await screen.findByText(/không chồng lấn/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Lưu transcript' })).toBeDisabled();
    expect(api.putTranscript).not.toHaveBeenCalled();
    change(input, srt);
    change(titleInput(), 'Bản mới');
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    expect(input).toHaveValue(srt);
    click('Lưu transcript');
    await screen.findByRole('button', { name: 'Chỉnh sửa bản chép lời' });
    expect(api.putTranscript).toHaveBeenCalledWith(id, { version: 4, segments });
    change(titleInput(), 'Bản mới nhất');
    click('Lưu thông tin');
    await waitFor(() => expect(api.updateLesson).toHaveBeenLastCalledWith(id, expect.objectContaining({ version: 5 })));
  });

  it('giữ phần transcript đang nhập khi xảy ra xung đột', async () => {
    api.putTranscript.mockRejectedValueOnce(requestError(409, 'STALE_VERSION'));
    mount();
    await heading();
    click('Chỉnh sửa bản chép lời');
    const input = screen.getByRole('textbox', { name: 'Nội dung SRT / VTT' });
    change(input, srt);
    click('Lưu transcript');
    expect(await screen.findByText('Bài đã được cập nhật ở nơi khác')).toBeInTheDocument();
    expect(input).toHaveValue(srt);
  });

  it('cảnh báo khi rời tuyến với nội dung chưa lưu', async () => {
    const router = mount();
    await heading();
    change(titleInput(), 'Chưa lưu');
    fireEvent.click(screen.getByRole('link', { name: 'Quay lại bài nghe' }));
    const dialog = await screen.findByRole('dialog', { name: 'Rời khỏi trình soạn bài?' });
    expect(router.state.location.pathname).toBe(edit);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Ở lại soạn bài' }));
    expect(titleInput()).toHaveValue('Chưa lưu');
  });
});

describe('Xem trước và xuất bản', () => {
  it('mở YouTube khi không nhúng được và hiển thị nguyên văn chuỗi từ API', async () => {
    const text = '<img src=x onerror=alert(1)>';
    api.getLesson.mockResolvedValue(detail({ ...draft, description: text, transcript: { available: true, segmentCount: 1 } }));
    api.getTranscript.mockResolvedValue({ version: 3, segments: [{ ...segments[0], text }] });
    api.startLessonPlayback.mockResolvedValue({
      sourceType: 'YOUTUBE',
      youtube: { videoId, embed: false, reason: 'NOT_EMBEDDABLE', watchUrl: `https://www.youtube.com/watch?v=${videoId}` },
    });
    mount();
    await heading();
    click('Xem trước như học viên');
    expect(await screen.findByRole('link', { name: 'Mở trên YouTube' })).toHaveAttribute('href', `https://www.youtube.com/watch?v=${videoId}`);
    expect(screen.getAllByText(text)).toHaveLength(2);
    expect(document.querySelector('img[src="x"]')).toBeNull();
    expect(api.startLessonPlayback).toHaveBeenCalledWith(id);
    expect(api.getProgress).not.toHaveBeenCalled();
    expect(api.putProgress).not.toHaveBeenCalled();
    expect(api.listNotes).not.toHaveBeenCalled();
  });

  it('dọn phiên MP4 khi đóng xem trước và khi rời tuyến', async () => {
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => undefined);
    vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => undefined);
    api.getLesson.mockResolvedValue(detail(mp4));
    api.startLessonPlayback.mockResolvedValue({
      sourceType: 'UPLOAD', stream: {
        url: '/media/test/stream', credential: 'COOKIE',
        expiresAt: new Date(Date.now() + 300_000).toISOString(),
        renewAfter: new Date(Date.now() + 240_000).toISOString(),
      },
    });
    const router = mount();
    await heading();
    click('Xem trước như học viên');
    await waitFor(() => expect(document.querySelector('video')).toHaveAttribute('src', '/media/test/stream'));
    click('Đóng xem trước');
    await waitFor(() => expect(api.clearMediaPlayback).toHaveBeenCalledWith(mediaId));
    click('Xem trước như học viên');
    await waitFor(() => expect(document.querySelector('video')).toHaveAttribute('src', '/media/test/stream'));
    await act(async () => { await router.navigate(list); });
    await waitFor(() => expect(api.clearMediaPlayback).toHaveBeenCalledTimes(2));
    expect(api.getProgress).not.toHaveBeenCalled();
    expect(api.putProgress).not.toHaveBeenCalled();
    expect(api.listNotes).not.toHaveBeenCalled();
  });

  it.each(['topic', 'level'] as const)('yêu cầu %s và chặn xuất bản trước khi lưu', async (field) => {
    api.getLesson.mockResolvedValue(detail({ ...draft, [field]: null }));
    api.updateLesson.mockResolvedValue(detail({ ...draft, version: 4 }));
    mount();
    const publish = await screen.findByRole('button', { name: 'Xuất bản' });
    expect(publish).toBeDisabled();
    change(screen.getByRole('combobox', { name: field === 'topic' ? 'Chủ đề' : 'Trình độ' }), draft[field] ?? '');
    expect(publish).toBeDisabled();
    expect(screen.getByText('Hãy lưu các thay đổi trước khi xuất bản.')).toBeInTheDocument();
    click('Lưu thông tin');
    await waitFor(() => expect(publish).toBeEnabled());
    expect(api.publishLesson).not.toHaveBeenCalled();
  });

  it('xuất bản sau xác nhận với version mới nhất và hiển thị các liên kết', async () => {
    api.updateLesson.mockResolvedValue(detail({ ...draft, title: 'Bài sắp xuất bản', version: 4 }));
    api.publishLesson.mockResolvedValue({ ...draft, title: 'Bài sắp xuất bản', status: 'PUBLISHED', version: 5 });
    mount();
    await heading();
    change(titleInput(), 'Bài sắp xuất bản');
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    await confirmPublish();
    expect(await screen.findByText('Đã xuất bản')).toBeInTheDocument();
    expect(api.publishLesson).toHaveBeenCalledWith(id, 4);
    expect(screen.getByRole('link', { name: 'Mở thư viện bài nghe' })).toHaveAttribute('href', '/learner/listening?tab=catalog');
    expect(screen.getByRole('link', { name: 'Quản lý bài nghe' })).toHaveAttribute('href', list);
  });

  it.each([
    [400, 'VALIDATION_FAILED', { field: 'topic' }, /Vui lòng chọn chủ đề trước khi xuất bản/],
    [409, 'LINKED_QUIZ_INVALID', undefined, /Hãy chọn quiz đã xuất bản thuộc Phần 1 đến 4/],
    [409, 'STALE_VERSION', undefined, 'Bài đã được cập nhật ở nơi khác'],
  ] as const)('hiển thị lỗi xuất bản %s %s', async (status, code, details, message) => {
    api.publishLesson.mockRejectedValue(requestError(status, code, details));
    mount();
    await heading();
    await confirmPublish();
    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(api.publishLesson).toHaveBeenCalledWith(id, 3);
  });
});
