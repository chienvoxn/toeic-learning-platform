import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cancelExamImport, commitExamImport, getExamImport, uploadExamPackage } from '@/api/examImport';
import { setAuthToken } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import { TeacherExamImportPage } from '@/pages/teacher/TeacherExamImportPage';
import type { ImportJob, OwnerPreview, ResultRef, ValidationReport } from '@/types/examImport';
import { ExamValidationReport } from './ExamValidationReport';
import { examImportProblem } from './examImportMessages';

const auth = vi.hoisted(() => ({ allowed: true, userId: 'teacher' as string | null, logout: vi.fn() }));
vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: auth.userId ? { userId: auth.userId } : null,
    hasPermission: (permission: string) => auth.allowed && permission === 'content:write',
    logout: auth.logout,
  }),
}));

const base = '/ms/v1/contents/imports';
const job: ImportJob = {
  importId: 'job-1',
  kind: 'EXAM',
  state: 'VALIDATED',
  createdAt: '2026-12-03T00:00:00Z',
  expiresAt: '2026-12-04T00:00:00Z',
  summary: { countsByPart: { 5: 1, 6: 0, 7: 0 }, errors: 0, warnings: 1 },
};
const reportFixture: ValidationReport = {
  schemaVersion: 1,
  source: { sourceId: 'registry-test', revision: '1', approved: true },
  counts: { quizzes: 1, questions: 1, groups: 0, warnings: 1, errors: 0, missingExplanation: 1, byPart: job.summary.countsByPart },
  items: [{ sourceItemId: 'q-1', severity: 'WARN', code: 'ITEM_EXPLANATION_MISSING' }],
  quarantined: [],
  truncated: false,
};
const malicious = '<img src=x onerror=alert(1)>';
const previewFixture: OwnerPreview = {
  importId: job.importId, quizKey: 'reading-5', page: 1, pageSize: 20, totalPages: 2, totalQuestions: 21,
  quizzes: [{ quizKey: 'reading-5', title: malicious, part: 5, premium: false, questionCount: 21 }],
  questions: [{
    sourceItemId: 'q-1', position: 1, groupKey: 'g-1', prompt: malicious,
    options: [{ key: 'A', text: malicious }], correct: 'A',
    explanation: { vi: 'preview-answer-canary', en: null },
    passage: { ref: 'passage-1', text: malicious },
  }],
};
const activeRef: ResultRef = { position: 1, kind: 'QUIZ', id: 'quiz-1', title: 'Reading 5', status: 'DRAFT', outputState: 'ACTIVE' };

function mockXhr() {
  const xhr = {
    open: vi.fn(),
    setRequestHeader: vi.fn(),
    send: vi.fn(),
    abort: vi.fn(),
    getResponseHeader: vi.fn(() => '37'),
    upload: { onprogress: null as ((event: ProgressEvent) => void) | null },
    onload: null as (() => void) | null,
    status: 201,
    response: job as unknown,
  };
  vi.stubGlobal('XMLHttpRequest', class { constructor() { return xhr; } });
  return xhr;
}

beforeEach(() => {
  auth.allowed = true;
  auth.userId = 'teacher';
  auth.logout.mockClear();
  vi.stubGlobal('fetch', vi.fn(() => { throw new Error('Unexpected fetch'); }));
  vi.stubGlobal('XMLHttpRequest', class { constructor() { throw new Error('Unexpected XHR'); } });
});

function renderPage(path = '/teacher/quizzes/import') {
  const tree = () => (
    <MemoryRouter initialEntries={[path]}>
      <Link to="/teacher/quizzes/import/job-2">Mở job 2</Link>
      <Routes>
        <Route path="/teacher/quizzes/import/:importId?" element={<TeacherExamImportPage />} />
      </Routes>
    </MemoryRouter>
  );
  const view = render(tree());
  return { ...view, refresh: () => view.rerender(tree()) };
}

function selectAndUpload() {
  fireEvent.change(screen.getByLabelText('Chọn gói đề thi (.zip)'), { target: { files: [new File(['zip'], 'exam.zip')] } });
  const submit = screen.getByRole<HTMLButtonElement>('button', { name: 'Tải gói lên' });
  submit.focus();
  expect(submit).toHaveFocus();
  expect(submit).toHaveAttribute('type', 'submit');
  act(() => submit.form?.requestSubmit(submit));
}

describe('Teacher Exam Package screen', () => {
  it('shows progress, report, paged preview and a draft link, then commits only once', async () => {
    const xhr = mockXhr();
    const reportWithUnexpectedFields = { ...reportFixture, answer: 'unexpected-answer', correct: 'unexpected-correct', key: 'unexpected-key' };
    const mockedFetch = vi.fn().mockResolvedValueOnce(Response.json({ ...job, report: reportWithUnexpectedFields }))
      .mockResolvedValueOnce(Response.json(previewFixture))
      .mockResolvedValueOnce(Response.json({ ...previewFixture, page: 2, questions: [],
        quizzes: [...previewFixture.quizzes, { quizKey: 'reading-7', title: 'Đọc hiểu', part: 7, premium: false, questionCount: 1 }],
      }))
      .mockResolvedValueOnce(Response.json({
        ...previewFixture, quizKey: 'reading-7', totalPages: 1, totalQuestions: 1,
        quizzes: [{ quizKey: 'reading-7', title: 'Đọc hiểu', part: 7, premium: false, questionCount: 1 }],
      }))
      .mockResolvedValueOnce(Response.json({
      importId: job.importId,
      state: 'COMMITTED',
      resultRefs: [activeRef],
    }));
    vi.stubGlobal('fetch', mockedFetch);
    renderPage();
    selectAndUpload();
    act(() => xhr.upload.onprogress?.(new ProgressEvent('progress', { lengthComputable: true, loaded: 20, total: 100 })));
    expect(screen.getByRole('progressbar', { name: 'Tiến độ tải gói' })).toHaveValue(20);
    act(() => xhr.upload.onprogress?.(new ProgressEvent('progress', { lengthComputable: true, loaded: 100, total: 100 })));
    expect(screen.getByText(/100%.*Đang kiểm tra gói/)).toBeVisible();
    act(() => xhr.onload?.());
    expect(await screen.findByRole('heading', { name: 'Gói đã qua kiểm tra.' })).toHaveFocus();
    expect(screen.getByRole('region', { name: 'Báo cáo kiểm tra gói' }).closest('[aria-live]')).toHaveAttribute('aria-live', 'polite');
    expect(await screen.findByText(/registry-test/)).toBeVisible();
    expect(screen.queryByText(/unexpected-answer|unexpected-correct|unexpected-key/)).toBeNull();
    expect(screen.queryByText('Đáp án đúng: A')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Xem trước gói' }));
    expect(await screen.findByRole('heading', { name: 'Xem trước dành cho chủ gói' })).toHaveFocus();
    expect(screen.getByText('Đáp án đúng: A')).toBeVisible();
    expect(screen.getAllByText(malicious, { exact: false }).length).toBeGreaterThanOrEqual(4);
    expect(document.querySelector('img')).toBeNull();
    expect(mockedFetch).toHaveBeenNthCalledWith(2, `${base}/job-1/preview`, expect.objectContaining({ cache: 'no-store' }));
    fireEvent.click(screen.getByRole('button', { name: 'Trang sau' }));
    expect(await screen.findByText(/Trang 2\/2/)).toBeVisible();
    expect(mockedFetch).toHaveBeenNthCalledWith(3, `${base}/job-1/preview?quizKey=reading-5&page=2`, expect.objectContaining({ cache: 'no-store' }));
    const quizSelect = screen.getByRole('combobox', { name: 'Đề xem trước' });
    quizSelect.focus();
    expect(quizSelect).toHaveFocus();
    fireEvent.change(quizSelect, { target: { value: 'reading-7' } });
    expect(await screen.findByRole('heading', { name: 'Part 7 · Đọc hiểu' })).toBeVisible();
    expect(mockedFetch).toHaveBeenNthCalledWith(4, `${base}/job-1/preview?quizKey=reading-7&page=1`, expect.objectContaining({ cache: 'no-store' }));
    const commit = screen.getByRole('button', { name: 'Tạo bản nháp' });
    act(() => { fireEvent.click(commit); fireEvent.click(commit); });
    expect(mockedFetch.mock.calls.filter(([url]) => String(url).endsWith('/commit'))).toHaveLength(1);
    expect(await screen.findByRole('link', { name: 'Reading 5' })).toHaveAttribute('href', '/teacher/quizzes/quiz-1/edit');
    expect(screen.queryByText('Đáp án đúng: A')).toBeNull();
  });

  it('shows REJECTED as a normal validation report without commit', async () => {
    const xhr = mockXhr();
    const rejected = { ...job, state: 'REJECTED', summary: { ...job.summary, errors: 1, warnings: 0 } };
    xhr.response = rejected;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(rejected)));
    renderPage();
    selectAndUpload();
    act(() => xhr.onload?.());
    expect(await screen.findByRole('region', { name: 'Báo cáo kiểm tra gói' })).toHaveTextContent('1 lỗi');
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Tạo bản nháp' })).toBeNull();
  });

  it('links to the previous job for a duplicate upload', async () => {
    const xhr = mockXhr();
    xhr.status = 200;
    xhr.response = { ...job, duplicate: true };
    renderPage();
    selectAndUpload();
    act(() => xhr.onload?.());
    expect(await screen.findByRole('link', { name: 'Mở gói nhập trước đó' })).toHaveAttribute('href', '/teacher/quizzes/import/job-1');
  });

  it('cancels a loaded job and disables commit after cancellation', async () => {
    const mockedFetch = vi.fn().mockResolvedValueOnce(Response.json(job))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', mockedFetch);
    renderPage('/teacher/quizzes/import/job-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Hủy gói nhập' }));
    expect(mockedFetch).toHaveBeenLastCalledWith(`${base}/job-1`, expect.objectContaining({ method: 'DELETE' }));
    expect(await screen.findByRole('heading', { name: 'Đã hủy gói nhập.' })).toHaveFocus();
    expect(screen.queryByRole('button', { name: 'Tạo bản nháp' })).toBeNull();
  });

  it('aborts the upload on unmount', () => {
    const xhr = mockXhr();
    const view = renderPage();
    selectAndUpload();
    view.unmount();
    expect(xhr.abort).toHaveBeenCalledOnce();
  });

  it('requires content:write before loading a job', () => {
    auth.allowed = false;
    renderPage('/teacher/quizzes/import/job-1');
    expect(screen.getByRole('heading', { name: 'Không có quyền truy cập' })).toBeVisible();
    expect(fetch).not.toHaveBeenCalled();
  });

  it('disables upload for a non-ZIP or a ZIP over 20 MiB', () => {
    const xhr = mockXhr();
    renderPage();
    const input = screen.getByLabelText('Chọn gói đề thi (.zip)');
    const button = screen.getByRole('button', { name: 'Tải gói lên' });
    fireEvent.change(input, { target: { files: [new File(['data'], 'exam.txt')] } });
    expect(screen.getByRole('alert')).toHaveTextContent('Hãy chọn tệp ZIP có nội dung.');
    expect(button).toBeDisabled();
    const large = new File(['zip'], 'large.zip');
    Object.defineProperty(large, 'size', { value: 20 * 1024 * 1024 + 1 });
    fireEvent.change(input, { target: { files: [large] } });
    expect(screen.getByRole('alert')).toHaveTextContent('Gói đề thi vượt quá 20 MiB.');
    expect(button).toBeDisabled();
    expect(xhr.send).not.toHaveBeenCalled();
  });

  it('aborts the previous job request and ignores its response after changing importId', async () => {
    let resolveOld!: (response: Response) => void;
    const mockedFetch = vi.fn()
      .mockReturnValueOnce(new Promise<Response>(resolve => { resolveOld = resolve; }))
      .mockResolvedValueOnce(Response.json({ ...job, importId: 'job-2', state: 'CANCELLED' }));
    vi.stubGlobal('fetch', mockedFetch);
    renderPage('/teacher/quizzes/import/job-1');
    expect(screen.getByText('Đang tải trạng thái gói…')).toBeVisible();
    const firstSignal = mockedFetch.mock.calls[0][1].signal as AbortSignal;
    fireEvent.click(screen.getByRole('link', { name: 'Mở job 2' }));
    expect(firstSignal.aborted).toBe(true);
    expect(await screen.findByRole('heading', { name: 'Đã hủy gói nhập.' })).toBeVisible();
    await act(async () => resolveOld(Response.json(job)));
    expect(screen.queryByRole('heading', { name: 'Gói đã qua kiểm tra.' })).toBeNull();
  });

  it('allows a manual retry after a temporary upload failure', async () => {
    const first = mockXhr();
    renderPage();
    selectAndUpload();
    first.status = 503;
    first.response = { code: 'DEPENDENCY_UNAVAILABLE', message: 'Private server details' };
    act(() => first.onload?.());
    expect(await screen.findByRole('alert')).toHaveTextContent('Dịch vụ tạm thời không khả dụng.');
    const second = mockXhr();
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(job)));
    fireEvent.click(screen.getByRole('button', { name: 'Thử tải gói lại' }));
    expect(second.send).toHaveBeenCalledOnce();
    act(() => second.onload?.());
    expect(await screen.findByRole('heading', { name: 'Gói đã qua kiểm tra.' })).toBeVisible();
  });

  it('uses the existing logout flow on HTTP 401', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({ message: 'Private server details' }, { status: 401 })));
    renderPage('/teacher/quizzes/import/job-1');
    expect(await screen.findByRole('alert')).toHaveTextContent('Phiên đăng nhập đã hết hạn.');
    expect(auth.logout).toHaveBeenCalledOnce();
  });

  it.each([
    [403, 'FORBIDDEN', 'Bạn không có quyền thực hiện thao tác này.'],
    [404, 'NOT_FOUND', 'Không tìm thấy gói nhập hoặc gói không thuộc tài khoản của bạn.'],
    [404, 'IMPORT_DISABLED', 'Tính năng nhập gói đang tắt.'],
    [400, 'IMPORT_NOT_A_PACKAGE', 'Tệp không phải là gói ZIP hợp lệ.'],
    [400, 'IMPORT_ARCHIVE_UNSAFE', 'Gói ZIP không đáp ứng yêu cầu an toàn.'],
    [413, 'IMPORT_PACKAGE_TOO_LARGE', 'Gói đề thi vượt quá 20 MiB.'],
    [429, 'IMPORT_ACTIVE_LIMIT', 'Bạn đã đạt giới hạn gói đang xử lý. Thời gian chờ: 37 giây.'],
    [429, 'IMPORT_BUSY', 'Hệ thống đang bận. Vui lòng thử lại sau. Thời gian chờ: 37 giây.'],
    [507, 'INSUFFICIENT_STORAGE', 'Máy chủ thiếu dung lượng lưu trữ. Vui lòng thử lại sau.'],
    [500, 'UNKNOWN', 'Không thể hoàn tất thao tác nhập gói.'],
  ])('shows safe upload feedback for %s %s', async (status, code, message) => {
    const xhr = mockXhr();
    renderPage();
    selectAndUpload();
    xhr.status = status;
    xhr.response = { code, message: 'Private server details' };
    act(() => xhr.onload?.());
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(screen.queryByText(/Private server details/)).toBeNull();
    if (code === 'IMPORT_DISABLED') expect(screen.getByRole('button', { name: 'Tải gói lên' })).toBeDisabled();
  });

  it.each([
    ['IMPORT_IN_PROGRESS', 'Gói đang được xử lý. Hãy tải lại trạng thái.'],
    ['IMPORT_STATE_INVALID', 'Trạng thái gói đã thay đổi. Hãy tải lại trạng thái.'],
  ].flatMap(([code, message]) => [
    ['Tạo bản nháp', 'POST', code, message],
    ['Hủy gói nhập', 'DELETE', code, message],
  ]))('requires manual reload after %s returns %s conflict %s', async (label, method, code, message) => {
    const mockedFetch = vi.fn().mockResolvedValueOnce(Response.json(job))
      .mockResolvedValueOnce(Response.json({ code }, { status: 409 }))
      .mockResolvedValueOnce(Response.json(job));
    vi.stubGlobal('fetch', mockedFetch);
    renderPage('/teacher/quizzes/import/job-1');
    const action = await screen.findByRole('button', { name: label });
    fireEvent.click(action);
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(action).toBeDisabled();
    expect(mockedFetch).toHaveBeenLastCalledWith(expect.any(String), expect.objectContaining({ method }));
    expect(mockedFetch).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: 'Tải lại trạng thái' }));
    expect(mockedFetch).toHaveBeenCalledTimes(3);
  });

  it('offers a new upload when commit returns IMPORT_EXPIRED', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json(job))
      .mockResolvedValueOnce(Response.json({ code: 'IMPORT_EXPIRED' }, { status: 410 })));
    renderPage('/teacher/quizzes/import/job-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Tạo bản nháp' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Hãy tải gói lên lại.');
    expect(screen.queryByRole('button', { name: 'Tạo bản nháp' })).toBeNull();
    fireEvent.click(screen.getByRole('link', { name: 'Chọn gói mới' }));
    expect(screen.getByLabelText('Chọn gói đề thi (.zip)')).toBeVisible();
  });

  it('lists both active and deleted results from IMPORT_ALREADY_COMMITTED', async () => {
    const xhr = mockXhr();
    renderPage();
    selectAndUpload();
    xhr.status = 409;
    xhr.response = {
      code: 'IMPORT_ALREADY_COMMITTED', message: 'Private server details', retryable: false,
      details: { importId: job.importId, resultRefs: [activeRef, { ...activeRef, id: 'quiz-2', title: 'Đề cũ', outputState: 'DELETED' }] },
    };
    act(() => xhr.onload?.());
    expect(await screen.findByRole('alert')).toHaveTextContent('Gói này đã được nhập.');
    expect(screen.getByRole('link', { name: 'Mở gói đã nhập' })).toHaveAttribute('href', '/teacher/quizzes/import/job-1');
    expect(screen.getByRole('link', { name: 'Reading 5' })).toHaveAttribute('href', '/teacher/quizzes/quiz-1/edit');
    expect(screen.getByText('Đề cũ · Đã xóa')).toBeVisible();
    expect(screen.queryByRole('link', { name: 'Đề cũ' })).toBeNull();
  });

  it('reads resultRefs from a reloaded committed job without a commit request', async () => {
    const mockedFetch = vi.fn().mockImplementation((url: RequestInfo | URL) => {
      if (String(url).endsWith('/ms/v1/contents/quizzes/mine')) {
        return Promise.resolve(Response.json([]));
      }
      return Promise.resolve(Response.json({ ...job, state: 'COMMITTED', resultRefs: [activeRef] }));
    });
    vi.stubGlobal('fetch', mockedFetch);
    renderPage('/teacher/quizzes/import/job-1');
    expect(await screen.findByRole('link', { name: 'Reading 5' })).toBeVisible();
    expect(mockedFetch.mock.calls.filter(([url]) => String(url).endsWith('/commit'))).toHaveLength(0);
    expect(mockedFetch.mock.calls.some(([url]) => String(url) === `${base}/job-1`)).toBe(true);
    expect(mockedFetch.mock.calls.some(([url]) => String(url) === '/ms/v1/contents/quizzes/mine')).toBe(true);
  });

  it.each(['logout', 'account switch', 'unmount'])('drops owner preview on %s without persisting or logging answers', async transition => {
    const storage = vi.spyOn(Storage.prototype, 'setItem');
    const history = vi.spyOn(window.history, 'pushState');
    const replaceHistory = vi.spyOn(window.history, 'replaceState');
    const logs = ['log', 'warn', 'error', 'info', 'debug'].map(level =>
      vi.spyOn(console, level as 'log').mockImplementation(() => {}));
    const idb = vi.fn();
    vi.stubGlobal('indexedDB', { open: idb });
    try {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json(job))
        .mockResolvedValueOnce(Response.json(previewFixture))
        .mockResolvedValueOnce(Response.json({ code: 'IMPORT_NOT_FOUND', message: '', retryable: false }, { status: 404 })));
      const view = renderPage('/teacher/quizzes/import/job-1');
      fireEvent.click(await screen.findByRole('button', { name: 'Xem trước gói' }));
      expect(await screen.findByText('preview-answer-canary')).toBeVisible();
      if (transition === 'unmount') {
        view.unmount();
      } else {
        auth.userId = transition === 'logout' ? null : 'second-teacher';
        view.refresh();
        if (auth.userId) await screen.findByRole('alert');
      }
      expect(screen.queryByText('preview-answer-canary')).toBeNull();
      expect(storage).not.toHaveBeenCalled();
      expect(idb).not.toHaveBeenCalled();
      expect(history).not.toHaveBeenCalled();
      expect(replaceHistory).not.toHaveBeenCalled();
      for (const log of logs) expect(log).not.toHaveBeenCalled();
    } finally {
      storage.mockRestore();
      history.mockRestore();
      replaceHistory.mockRestore();
      for (const log of logs) log.mockRestore();
    }
  });

  it('clears preview answers when the owner closes preview', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json(job)).mockResolvedValueOnce(Response.json(previewFixture)));
    renderPage('/teacher/quizzes/import/job-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Xem trước gói' }));
    expect(await screen.findByText('preview-answer-canary')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Đóng xem trước' }));
    expect(screen.queryByText('preview-answer-canary')).toBeNull();
    expect(screen.getByRole('heading', { name: 'Đã đóng bản xem trước.' })).toHaveFocus();
  });

  it('shows safe feedback for an invalid preview parameter', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(Response.json(job))
      .mockResolvedValueOnce(Response.json({
        code: 'INVALID_PARAMETER', message: 'Private server details', retryable: false, details: { field: 'page' },
      }, { status: 400 })));
    renderPage('/teacher/quizzes/import/job-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Xem trước gói' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Đề hoặc trang xem trước không hợp lệ.');
    expect(screen.queryByText(/Private server details/)).toBeNull();
  });
});

afterEach(() => {
  cleanup();
  setAuthToken(null);
  vi.unstubAllGlobals();
});

describe('Exam Package transport', () => {
  it('sends multipart and the existing Bearer credential, then reports real upload progress', async () => {
    const xhr = mockXhr();
    setAuthToken('test-token');
    const file = new File(['zip'], 'exam.zip');
    const onProgress = vi.fn();
    const request = uploadExamPackage(file, new AbortController().signal, onProgress);

    expect(xhr.open).toHaveBeenCalledWith('POST', base);
    expect(xhr.setRequestHeader.mock.calls).toEqual([['Authorization', 'Bearer test-token']]);
    const form = xhr.send.mock.calls[0][0] as FormData;
    expect([...form.keys()]).toEqual(['file']);
    expect(form.get('file')).toEqual(file);
    xhr.upload.onprogress?.(new ProgressEvent('progress', { lengthComputable: true, loaded: 25, total: 100 }));
    xhr.upload.onprogress?.(new ProgressEvent('progress', { lengthComputable: true, loaded: 100, total: 100 }));
    expect(onProgress.mock.calls).toEqual([[25], [100]]);
    xhr.onload?.();
    await expect(request).resolves.toEqual(job);
    expect(xhr.upload.onprogress).toBeNull();
  });

  it('aborts the native request and detaches callbacks', async () => {
    const xhr = mockXhr();
    const controller = new AbortController();
    const request = uploadExamPackage(new File(['zip'], 'exam.zip'), controller.signal, vi.fn());
    controller.abort();
    await expect(request).rejects.toHaveProperty('name', 'AbortError');
    expect(xhr.abort).toHaveBeenCalledOnce();
    expect(xhr.onload).toBeNull();
    expect(xhr.upload.onprogress).toBeNull();
  });

  it('uses the job URL and passes the signal for reload, commit and cancel', async () => {
    const mockedFetch = vi.fn().mockResolvedValueOnce(Response.json(job))
      .mockResolvedValueOnce(Response.json({ importId: job.importId, state: 'COMMITTED', resultRefs: [] }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', mockedFetch);
    const { signal } = new AbortController();
    const url = `${base}/job-1`;
    await expect(getExamImport(job.importId, signal)).resolves.toEqual(job);
    await expect(commitExamImport(job.importId, signal)).resolves.toHaveProperty('state', 'COMMITTED');
    await cancelExamImport(job.importId, signal);
    expect(mockedFetch).toHaveBeenNthCalledWith(1, url, expect.objectContaining({ signal, cache: 'no-store' }));
    expect(mockedFetch).toHaveBeenNthCalledWith(2, `${url}/commit`, expect.objectContaining({ signal, method: 'POST', body: '{}' }));
    expect(mockedFetch).toHaveBeenNthCalledWith(3, url, expect.objectContaining({ signal, method: 'DELETE' }));
  });

  it('reads Retry-After for a busy upload and discards the server message from feedback', async () => {
    const xhr = mockXhr();
    const request = uploadExamPackage(new File(['zip'], 'exam.zip'), new AbortController().signal, vi.fn());
    xhr.status = 429;
    xhr.response = { code: 'IMPORT_BUSY', message: 'Private server details' };
    xhr.onload?.();
    await expect(request.catch(examImportProblem)).resolves.toMatchObject({
      message: 'Hệ thống đang bận. Vui lòng thử lại sau.',
      retry: true,
      waitSeconds: 37,
    });
  });

  it('reads retryAfterSeconds from error details when the header is absent', () => {
    expect(examImportProblem(new ApiError(429, 'Private server details', {
      code: 'IMPORT_BUSY', message: 'Private server details', retryable: true, details: { retryAfterSeconds: 17 },
    }))).toMatchObject({ waitSeconds: 17, retry: true });
  });
});

describe('Exam Package feedback', () => {
  it.each([
    [401, undefined, 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.'],
    [403, undefined, 'Bạn không có quyền thực hiện thao tác này.'],
    [404, undefined, 'Không tìm thấy gói nhập hoặc gói không thuộc tài khoản của bạn.'],
    [404, 'IMPORT_DISABLED', 'Tính năng nhập gói đang tắt.'],
    [400, 'IMPORT_NOT_A_PACKAGE', 'Tệp không phải là gói ZIP hợp lệ.'],
    [400, 'IMPORT_ARCHIVE_UNSAFE', 'Gói ZIP không đáp ứng yêu cầu an toàn.'],
    [413, 'IMPORT_PACKAGE_TOO_LARGE', 'Gói đề thi vượt quá 20 MiB.'],
    [429, 'IMPORT_ACTIVE_LIMIT', 'Bạn đã đạt giới hạn gói đang xử lý.'],
    [409, 'IMPORT_ALREADY_COMMITTED', 'Gói này đã được nhập.'],
    [409, 'IMPORT_IN_PROGRESS', 'Gói đang được xử lý. Hãy tải lại trạng thái.'],
    [409, 'IMPORT_STATE_INVALID', 'Trạng thái gói đã thay đổi. Hãy tải lại trạng thái.'],
    [410, 'IMPORT_EXPIRED', 'Gói đã hết hạn. Hãy tải gói lên lại.'],
    [503, 'DEPENDENCY_UNAVAILABLE', 'Dịch vụ tạm thời không khả dụng. Vui lòng thử lại.'],
    [507, 'INSUFFICIENT_STORAGE', 'Máy chủ thiếu dung lượng lưu trữ. Vui lòng thử lại sau.'],
    [500, 'UNKNOWN', 'Không thể hoàn tất thao tác nhập gói.'],
  ])('maps %s %s to safe Vietnamese feedback', (status, code, message) => {
    expect(examImportProblem(new ApiError(status, 'Private server details', { code })).message).toBe(message);
  });

  it('labels errors and warnings, escapes source text and ignores extra answer fields', () => {
    const leaked = { answer: 'answer-canary', correct: 'correct-canary', key: 'key-canary' };
    const report = {
      schemaVersion: 1,
      source: { sourceId: 'source', name: malicious, revision: '1', approved: false },
      counts: reportFixture.counts,
      items: [
        { sourceItemId: 'Q1', severity: 'ERROR', code: 'SOURCE_NOT_APPROVED', ...leaked },
        { sourceItemId: 'Q2', severity: 'WARN', code: 'ITEM_EXPLANATION_MISSING', field: 'explanation' },
      ],
      quarantined: [{ sourceItemId: 'Q1', reason: 'SOURCE_NOT_APPROVED' }],
      truncated: true,
      ...leaked,
    } satisfies ValidationReport & typeof leaked;
    const { container } = render(<ExamValidationReport job={job} report={report} />);
    expect(screen.getByText(/Part 5/)).toHaveTextContent('1 câu hỏi');
    expect(screen.getByText(/Chưa duyệt/)).toHaveTextContent(malicious);
    expect(screen.getByText('Lỗi', { exact: true })).toBeVisible();
    expect(screen.getByText('Cảnh báo', { exact: true })).toBeVisible();
    expect(screen.getByRole('region', { name: 'Mục bị cách ly' })).toHaveTextContent('Q1');
    expect(screen.getByText(/Danh sách mục đã được rút gọn/)).toBeVisible();
    expect(container.querySelector('img')).toBeNull();
    expect(container).not.toHaveTextContent(/answer-canary|correct-canary|key-canary/);
  });
});
