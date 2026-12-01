import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as listening from '@/api/listening';
import { emptyExerciseDraft, exerciseFormSchema } from '@/features/listening/exercises/exerciseDraft';
import { apiRequest } from '@/lib/api-client';
import { TeacherListeningEditorPage } from '@/pages/teacher/listening/TeacherListeningEditorPage';
import { ApiError } from '@/types/api';
import type { LessonDetail } from '@/types/listening';
import type { ExerciseDraft, ExerciseQuestion, ExerciseSet, PutExercisesRequest } from '@/types/listeningExercises';

const auth = vi.hoisted(() => ({ allowed: true }));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { userId: 'teacher' },
    hasPermission: (permission: string) => auth.allowed && permission === 'content:write',
    isLoading: false,
  }),
}));
vi.mock('@/lib/api-client', () => ({
  apiRequest: vi.fn(),
  getAuthToken: () => null,
}));
vi.mock('@/api/listening', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/listening')>(),
  getLesson: vi.fn(),
  getTranscript: vi.fn(),
  updateLesson: vi.fn(),
  putTranscript: vi.fn(),
  publishLesson: vi.fn(),
}));

const api = vi.mocked(listening);
const http = vi.mocked(apiRequest);
const loadExercises = vi.fn<() => Promise<ExerciseSet>>();
const saveExercises = vi.fn<(request: PutExercisesRequest) => Promise<ExerciseSet>>();
const id = '41111111-1111-4111-8111-111111111111';
const list = '/teacher/listening';
const edit = `${list}/${id}/edit`;
const path = `/ms/v1/contents/listening/lessons/${id}/exercises`;
const lesson: LessonDetail = {
  id, scope: 'CATALOG', status: 'DRAFT', isOwner: true, version: 3,
  title: 'Cuộc họp mẫu', description: null, topic: 'OFFICE', level: 'BEGINNER', linkedQuiz: null,
  source: { type: 'YOUTUBE', youtubeVideoId: 'AbCdEFgH123', embed: false },
  transcript: { available: false, segmentCount: 0 },
  createdAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-01T00:00:00Z', publishedAt: null,
};
const existing: ExerciseQuestion = {
  questionId: '42222222-2222-4222-8222-222222222222',
  position: 1, prompt: 'Cuộc họp diễn ra ở đâu?', options: { A: 'Văn phòng', B: 'Sân bay', C: 'Nhà ga' },
  correctChoice: 'A', explanation: null, startMs: null, endMs: null,
};
const srt = '1\n00:00:01,000 --> 00:00:02,500\nNội dung đang soạn';
const transcript = [{ startMs: 1000, endMs: 2500, text: 'Nội dung đang soạn' }];

function requestError(status: number, code: string, field?: string) {
  return new ApiError(status, code, { code, details: field ? { field } : null });
}

function mount() {
  const router = createMemoryRouter([
    { path: list, element: <h1>Danh sách bài nghe</h1> },
    { path: `${list}/:id/edit`, element: <TeacherListeningEditorPage /> },
  ], { initialEntries: [edit] });
  render(<RouterProvider router={router} />);
  return router;
}

const heading = () => screen.findByRole('heading', { name: 'Chỉnh sửa bài nghe' });
const button = (name: string) => screen.getByRole('button', { name });
const click = (name: string) => fireEvent.click(button(name));
const change = (input: HTMLElement, value: string) => fireEvent.change(input, { target: { value } });
const question = (position = 1) => within(screen.getByRole('group', { name: `Câu ${position}` }));
const label = (name: string, position = 1) => question(position).getByLabelText(name, { exact: true });
const title = () => screen.getByRole('textbox', { name: 'Tiêu đề bài nghe' });
const transcriptInput = () => screen.getByRole('textbox', { name: 'Nội dung SRT / VTT' });

async function openExercises() {
  click('Mở bài tập');
  await screen.findByRole('form', { name: 'Soạn bộ câu hỏi' });
}

function addQuestion(prompt: string, position: number, fourth?: string) {
  click('Thêm câu hỏi');
  change(label('Câu hỏi', position), prompt);
  change(label('Lựa chọn A', position), 'Thứ Hai');
  change(label('Lựa chọn B', position), 'Thứ Ba');
  change(label('Lựa chọn C', position), 'Thứ Tư');
  if (fourth) change(label('Lựa chọn D (tùy chọn)', position), fourth);
  change(label('Đáp án đúng', position), fourth ? 'D' : 'C');
}

beforeEach(() => {
  vi.resetAllMocks();
  auth.allowed = true;
  api.getLesson.mockResolvedValue(lesson);
  loadExercises.mockResolvedValue({ version: lesson.version, questions: [existing] });
  saveExercises.mockImplementation(async ({ version, questions }) => ({
    version: version + 1,
    questions: questions.map((item) => ({
      explanation: null, startMs: null, endMs: null, ...item, questionId: `server-${item.position}`,
    })),
  }));
  http.mockImplementation((endpoint, init) => {
    if (endpoint !== path) return Promise.resolve([]);
    if (init?.method === 'PUT') return saveExercises(JSON.parse(String(init.body)));
    return loadExercises();
  });
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('AT-X40b · Studio bài tập nghe', () => {
  it('chỉ tải khi mở và dùng văn bản thuần trong hai chế độ xem trước', async () => {
    const secret = '<img src=x onerror=alert(1)> Giải thích của chủ bài';
    const prompt = '<script>câu hỏi</script>';
    const storageWrite = vi.spyOn(Storage.prototype, 'setItem');
    mount();
    await heading();
    expect(screen.getByRole('heading', { name: 'Bài tập' })).toBeInTheDocument();
    expect(loadExercises).not.toHaveBeenCalled();
    await openExercises();
    expect(http).toHaveBeenCalledWith(path, { cache: 'no-store' });
    expect(loadExercises).toHaveBeenCalledTimes(1);
    change(label('Câu hỏi'), prompt);
    change(label('Giải thích (tùy chọn)'), secret);
    click('Xem trước bài tập');
    const dialog = await screen.findByRole('dialog', { name: 'Xem trước bài tập' });
    const preview = within(dialog);
    expect(preview.getByText('Chế độ người học')).toBeVisible();
    expect(preview.getByText(prompt)).toBeVisible();
    expect(preview.getAllByRole('radio')).toHaveLength(3);
    expect(preview.queryByText(/Đáp án đúng:/)).not.toBeInTheDocument();
    expect(preview.queryByText(secret)).not.toBeInTheDocument();
    fireEvent.click(preview.getByRole('button', { name: 'Hiện đáp án' }));
    expect(preview.getByText('Đáp án đúng: A')).toBeVisible();
    expect(preview.getByText(secret)).toBeVisible();
    expect(dialog.querySelector('script, img')).toBeNull();
    fireEvent.click(preview.getByRole('button', { name: 'Đóng' }));
    click('Xem trước bài tập');
    expect(within(await screen.findByRole('dialog')).queryByText(secret)).not.toBeInTheDocument();
    expect(storageWrite).not.toHaveBeenCalled();
    expect(saveExercises).not.toHaveBeenCalled();
  });

  it.each(['PRIVATE', 'NO_PERMISSION'] as const)('không mở bộ câu hỏi đối với %s', async (scenario) => {
    if (scenario === 'PRIVATE') api.getLesson.mockResolvedValue({ ...lesson, scope: 'PRIVATE' });
    else auth.allowed = false;
    mount();
    await screen.findByRole('heading', { name: scenario === 'PRIVATE' ? 'Không tìm thấy bài nghe' : 'Chỉnh sửa bài nghe' });
    expect(screen.queryByRole('heading', { name: 'Bài tập' })).not.toBeInTheDocument();
    expect(loadExercises).not.toHaveBeenCalled();
  });

  it('thêm, sửa, xóa, sắp xếp và dùng bản máy chủ trả về làm bản đã lưu', async () => {
    saveExercises.mockResolvedValueOnce({
      version: 4,
      questions: [{ ...existing, questionId: 'server-new', prompt: 'Câu đã được máy chủ lưu' }],
    });
    mount();
    await heading();
    await openExercises();
    change(label('Câu hỏi'), '  Câu hiện có đã sửa  ');
    addQuestion('Câu bốn lựa chọn', 2, 'Thứ Năm');
    change(label('Bắt đầu (ms, tùy chọn)', 2), '0');
    change(label('Kết thúc (ms, tùy chọn)', 2), '43200000');
    change(label('Giải thích (tùy chọn)', 2), '  Có trong đoạn nghe  ');
    addQuestion('Câu sẽ xóa', 3);
    click('Xóa câu 3');
    click('Đưa câu 2 lên');
    expect(label('Câu hỏi')).toHaveValue('Câu bốn lựa chọn');
    click('Lưu bài tập');
    expect(await screen.findByText('Đã lưu bài tập.')).toBeInTheDocument();
    expect(saveExercises).toHaveBeenCalledWith({
      version: 3,
      questions: [
        { position: 1, prompt: 'Câu bốn lựa chọn', options: { A: 'Thứ Hai', B: 'Thứ Ba', C: 'Thứ Tư', D: 'Thứ Năm' },
          correctChoice: 'D', startMs: 0, endMs: 43200000, explanation: 'Có trong đoạn nghe' },
        { position: 2, prompt: 'Câu hiện có đã sửa', options: existing.options, correctChoice: 'A' },
      ],
    });
    expect(label('Câu hỏi')).toHaveValue('Câu đã được máy chủ lưu');
    expect(button('Lưu bài tập')).toBeDisabled();
    expect(screen.queryByLabelText(/questionId/i)).not.toBeInTheDocument();
  });

  it('dùng OCC chung từ Thông tin qua Bài tập, Bản chép lời và Xuất bản, giữ các bản nháp', async () => {
    api.updateLesson.mockResolvedValueOnce({ ...lesson, version: 4 })
      .mockResolvedValueOnce({ ...lesson, version: 6, title: 'Tiêu đề mới' });
    api.putTranscript.mockResolvedValue({ version: 7, segments: transcript });
    api.publishLesson.mockResolvedValue({
      ...lesson, scope: 'CATALOG', linkedQuiz: null, version: 8, status: 'PUBLISHED',
    });
    mount();
    await heading();
    await openExercises();
    change(title(), 'Thay đổi đầu tiên');
    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');

    click('Chỉnh sửa bản chép lời');
    change(transcriptInput(), srt);
    change(title(), 'Tiêu đề mới');
    change(label('Câu hỏi'), 'Câu hỏi đang soạn');
    click('Lưu bài tập');
    await screen.findByText('Đã lưu bài tập.');
    expect(saveExercises).toHaveBeenCalledWith(expect.objectContaining({ version: 4 }));
    expect(title()).toHaveValue('Tiêu đề mới');
    expect(transcriptInput()).toHaveValue(srt);
    change(label('Câu hỏi'), 'Bản nháp bài tập sẽ bỏ');
    click('Hủy thay đổi bài tập');
    const discard = await screen.findByRole('dialog', { name: 'Bỏ thay đổi bài tập?' });
    fireEvent.click(within(discard).getByRole('button', { name: 'Bỏ thay đổi bài tập' }));
    expect(title()).toHaveValue('Tiêu đề mới');
    expect(transcriptInput()).toHaveValue(srt);
    expect(label('Câu hỏi')).toHaveValue('Câu hỏi đang soạn');

    click('Lưu thông tin');
    await screen.findByText('Đã lưu thay đổi.');
    expect(api.updateLesson).toHaveBeenLastCalledWith(id, expect.objectContaining({ version: 5 }));
    click('Lưu transcript');
    await screen.findByRole('button', { name: 'Chỉnh sửa bản chép lời' });
    expect(api.putTranscript).toHaveBeenCalledWith(id, { version: 6, segments: transcript });
    click('Xuất bản');
    const publish = await screen.findByRole('dialog', { name: 'Xác nhận xuất bản bài nghe' });
    fireEvent.click(within(publish).getByRole('button', { name: 'Xuất bản bài nghe' }));
    await waitFor(() => expect(api.publishLesson).toHaveBeenCalledWith(id, 7));
  });

  it('có thể xuất bản ngay sau PUT bài tập với version từ phản hồi', async () => {
    api.publishLesson.mockResolvedValue({ ...lesson, scope: 'CATALOG', linkedQuiz: null, status: 'PUBLISHED', version: 5 });
    mount();
    await heading();
    await openExercises();
    change(label('Câu hỏi'), 'Câu hỏi cập nhật');
    click('Lưu bài tập');
    await screen.findByText('Đã lưu bài tập.');
    click('Xuất bản');
    const publish = await screen.findByRole('dialog', { name: 'Xác nhận xuất bản bài nghe' });
    fireEvent.click(within(publish).getByRole('button', { name: 'Xuất bản bài nghe' }));
    await waitFor(() => expect(api.publishLesson).toHaveBeenCalledWith(id, 4));
  });

  it('giữ ba bản nháp qua 409 và tải lại cùng version mới trước khi lưu lại', async () => {
    saveExercises.mockRejectedValueOnce(requestError(409, 'STALE_VERSION'));
    api.getLesson.mockResolvedValueOnce(lesson).mockResolvedValueOnce({
      ...lesson, version: 7, title: 'Tiêu đề máy chủ', description: 'Mô tả mới nhất',
    });
    loadExercises.mockResolvedValueOnce({ version: 3, questions: [existing] })
      .mockResolvedValueOnce({ version: 7, questions: [{ ...existing, prompt: 'Câu hỏi máy chủ' }] });
    mount();
    await heading();
    await openExercises();
    click('Chỉnh sửa bản chép lời');
    change(transcriptInput(), srt);
    change(title(), 'Tiêu đề nháp');
    change(label('Câu hỏi'), 'Câu hỏi nháp');
    click('Lưu bài tập');
    expect(await screen.findByText('Bài đã được cập nhật ở nơi khác')).toBeInTheDocument();
    expect(label('Câu hỏi')).toHaveValue('Câu hỏi nháp');
    expect(button('Lưu bài tập')).toBeDisabled();
    click('Tải lại bản mới nhất');
    await screen.findByText(/Đã tải phiên bản mới. Bản nháp vẫn được giữ/);
    expect(label('Câu hỏi')).toHaveValue('Câu hỏi nháp');
    expect(title()).toHaveValue('Tiêu đề nháp');
    expect(transcriptInput()).toHaveValue(srt);
    expect(screen.getByRole('textbox', { name: /Mô tả/ })).toHaveValue('Mô tả mới nhất');
    expect(loadExercises).toHaveBeenCalledTimes(2);
    click('Lưu bài tập');
    expect(await screen.findByText('Đã lưu bài tập.')).toBeInTheDocument();
    expect(saveExercises).toHaveBeenLastCalledWith(expect.objectContaining({ version: 7 }));
  });

  it('phát hiện version GET lệch với trang trước khi cho phép ghi', async () => {
    loadExercises.mockResolvedValue({ version: 4, questions: [existing] });
    mount();
    await heading();
    await openExercises();
    expect(screen.getByText('Bài đã được cập nhật ở nơi khác')).toBeInTheDocument();
    change(label('Câu hỏi'), 'Đang sửa');
    expect(button('Lưu bài tập')).toBeDisabled();
    expect(saveExercises).not.toHaveBeenCalled();
  });

  it('gắn lỗi 400 details.field vào trường và giữ nội dung', async () => {
    saveExercises.mockRejectedValueOnce(requestError(400, 'VALIDATION_FAILED', 'options.B'));
    mount();
    await heading();
    await openExercises();
    change(label('Lựa chọn B'), 'Trường bị máy chủ từ chối');
    click('Lưu bài tập');
    const error = await screen.findByText('Máy chủ báo trường này không hợp lệ.');
    expect(error).toHaveAttribute('role', 'alert');
    expect(label('Lựa chọn B')).toHaveAttribute('aria-describedby', error.id);
    expect(label('Lựa chọn B')).toHaveValue('Trường bị máy chủ từ chối');
    expect(label('Lựa chọn A')).not.toHaveAttribute('aria-invalid');
  });

  it.each([
    [403, 'FORBIDDEN', 'Bạn cần quyền soạn nội dung (content:write) để mở bộ câu hỏi.'],
    [404, 'NOT_FOUND', 'Bài nghe không còn khả dụng.'],
    [413, 'PAYLOAD_TOO_LARGE', 'Bộ câu hỏi quá lớn'],
    [409, 'INVALID_STATE', 'Bài nghe đã được lưu trữ hoặc bị gỡ. Bộ câu hỏi chỉ có thể xem.'],
  ] as const)('xử lý PUT %i %s', async (status, code, message) => {
    saveExercises.mockRejectedValueOnce(requestError(status, code));
    mount();
    await heading();
    await openExercises();
    change(label('Câu hỏi'), 'Nội dung đã nhập');
    click('Lưu bài tập');
    expect(await screen.findByText(message)).toBeVisible();
    if (status === 403 || status === 404) {
      expect(screen.queryByLabelText('Đáp án đúng')).not.toBeInTheDocument();
      expect(button('Thử tải lại bài tập')).toBeEnabled();
    } else {
      expect(label('Câu hỏi')).toHaveValue('Nội dung đã nhập');
      if (status === 409) {
        expect(label('Câu hỏi')).toBeDisabled();
        expect(screen.queryByRole('button', { name: 'Lưu bài tập' })).not.toBeInTheDocument();
      } else {
        expect(button('Lưu bài tập')).toBeEnabled();
      }
    }
  });

  it('chỉ sửa được sau khi quyền và trạng thái cho phép', async () => {
    api.getLesson.mockResolvedValue({ ...lesson, status: 'ARCHIVED' });
    mount();
    expect(await screen.findByText('Bài nghe đã được lưu trữ')).toBeVisible();
    await openExercises();
    expect(label('Câu hỏi')).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Lưu bài tập' })).not.toBeInTheDocument();
    expect(button('Xem trước bài tập')).toBeEnabled();
  });

  it('xác nhận trước khi PUT mảng rỗng, cho phép quay lại chỉnh sửa', async () => {
    mount();
    await heading();
    await openExercises();
    click('Xóa câu 1');
    click('Lưu bài tập');
    const dialog = await screen.findByRole('dialog', { name: 'Xóa toàn bộ câu hỏi?' });
    expect(saveExercises).not.toHaveBeenCalled();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Hủy bỏ' }));
    expect(saveExercises).not.toHaveBeenCalled();
    click('Lưu bài tập');
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Xóa và lưu' }));
    await screen.findByText('Đã lưu bài tập.');
    expect(saveExercises).toHaveBeenCalledExactlyOnceWith({ version: 3, questions: [] });
    expect(screen.getByText('Chưa có câu hỏi.')).toBeVisible();
  });

  it('cảnh báo khi rời trang chỉ có bản nháp bài tập', async () => {
    const router = mount();
    await heading();
    await openExercises();
    change(label('Câu hỏi'), 'Đang soạn');
    fireEvent.click(screen.getByRole('link', { name: 'Quay lại bài nghe' }));
    const dialog = await screen.findByRole('dialog', { name: 'Rời khỏi trình soạn bài?' });
    expect(router.state.location.pathname).toBe(edit);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Ở lại soạn bài' }));
    expect(label('Câu hỏi')).toHaveValue('Đang soạn');
  });

  it('chặn đáp án D bị xóa, lựa chọn trùng, độ dài và khoảng thời gian sai trước PUT', async () => {
    mount();
    await heading();
    await openExercises();
    change(label('Lựa chọn D (tùy chọn)'), 'Khách sạn');
    change(label('Đáp án đúng'), 'D');
    change(label('Lựa chọn D (tùy chọn)'), '');
    change(label('Lựa chọn B'), ' VĂN PHÒNG ');
    change(label('Câu hỏi'), '🎧'.repeat(501));
    change(label('Kết thúc (ms, tùy chọn)'), '10');
    click('Lưu bài tập');
    expect(await screen.findByText('Nội dung tối đa 500 ký tự.')).toBeVisible();
    expect(screen.getByText('Chọn đáp án đúng trong các lựa chọn có nội dung.')).toBeVisible();
    expect(screen.getAllByText('Các lựa chọn phải khác nhau.')).toHaveLength(2);
    expect(screen.getByText('Nhập số nguyên từ 0 đến 43 200 000 ms.')).toBeVisible();
    expect(label('Đáp án đúng')).toHaveAttribute('aria-invalid', 'true');
    expect(saveExercises).not.toHaveBeenCalled();
  });
});

describe('Giới hạn dữ liệu bài tập theo Content', () => {
  const valid: ExerciseDraft = {
    ...emptyExerciseDraft(), prompt: '🎧'.repeat(500), options: { A: 'Một', B: 'Hai', C: 'Ba', D: '' }, correctChoice: 'C',
  };

  it('chấp nhận 0 hoặc 30 câu, ba hoặc bốn lựa chọn và mốc hợp lệ', () => {
    expect(exerciseFormSchema.safeParse({ questions: [] }).success).toBe(true);
    expect(exerciseFormSchema.safeParse({ questions: Array(30).fill(valid) }).success).toBe(true);
    const fourChoices: ExerciseDraft = {
      ...valid, options: { ...valid.options, D: '🎧'.repeat(200) }, correctChoice: 'D',
      explanation: '\n' + '🎧'.repeat(1000) + '\n', startMs: '0', endMs: '43200000',
    };
    expect(exerciseFormSchema.safeParse({ questions: [fourChoices] }).success).toBe(true);
    expect(exerciseFormSchema.safeParse({ questions: Array(31).fill(valid) }).success).toBe(false);
  });

  it.each([
    [{ prompt: '   ' }, 'prompt'],
    [{ prompt: 'a\tb' }, 'prompt'],
    [{ explanation: 'x'.repeat(1001) }, 'explanation'],
    [{ options: { ...valid.options, B: 'x'.repeat(201) } }, 'options.B'],
    [{ options: { ...valid.options, C: 'Ba\n' } }, 'options.C'],
    [{ startMs: '10', endMs: '10' }, 'endMs'],
    [{ startMs: '0', endMs: '43200001' }, 'endMs'],
    [{ startMs: '-1', endMs: '10' }, 'startMs'],
    [{ startMs: '1.5', endMs: '10' }, 'startMs'],
    [{ startMs: '0' }, 'endMs'],
  ] satisfies Array<[Partial<ExerciseDraft>, string]>)('từ chối dữ liệu sai tại %j (%s)', (input, field) => {
    const result = exerciseFormSchema.safeParse({ questions: [{ ...valid, ...input }] });
    expect(result.success).toBe(false);
    if (!result.success) {
      expect(result.error.issues.map((issue) => issue.path.slice(2).join('.'))).toContain(field);
    }
  });
});
