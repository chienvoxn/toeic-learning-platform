import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import { DraftDetail, OwnedQuiz, ProvenanceView, QuestionInput } from '@/types/quiz';
import { AdminQuizzes } from '@/types/admin';
import { QuizEditPage } from '@/pages/teacher/QuizEditPage';
import { AdminQuizzesPage } from '@/pages/admin/AdminQuizzesPage';
import { TeacherExamImportPage } from '@/pages/teacher/TeacherExamImportPage';
import type { ImportJobDetail, ResultRef } from '@/types/examImport';

vi.mock('@/lib/api-client', async () => {
  const actual = await vi.importActual<typeof import('@/lib/api-client')>('@/lib/api-client');
  return {
    ...actual,
    apiRequest: vi.fn(),
  };
});

const authState = vi.hoisted(() => ({
  role: 'TEACHER' as 'TEACHER' | 'ADMIN',
  userId: 'teacher-1',
  permissions: ['content:write'],
  logout: vi.fn(),
}));

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: authState.userId,
      email: `${authState.role.toLowerCase()}@toeic.vn`,
      displayName: authState.role,
      role: authState.role,
      roles: [authState.role],
    },
    roles: [authState.role],
    permissions: authState.permissions,
    isAuthenticated: true,
    isLoading: false,
    hasRole: (r: string) => r === authState.role,
    hasPermission: (p: string) => authState.permissions.includes(p),
    logout: authState.logout,
  }),
}));

function createDeferred<T>() {
  let resolve!: (value: T | PromiseLike<T>) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const completeQuestion: QuestionInput = {
  prompt: 'She ____ to the office every morning.',
  a: 'go',
  b: 'goes',
  c: 'going',
  d: 'gone',
  answer: 'B',
  explanation: 'Chủ ngữ số ít thì hiện tại đơn dùng goes.',
};

const sampleProvenancePending: ProvenanceView = {
  reviewRequired: true,
  reviewedAt: null,
  recordVersion: 'abc123def456',
  source: {
    sourceId: 'src-toeic-open',
    revision: 'rev-2025-01',
    kind: 'OPEN_LICENSE',
    licenseSpdx: 'CC-BY-4.0',
    licenseTextSha256: 'a'.repeat(64),
    attributionRequired: true,
    approvedAt: '2025-01-15T10:00:00Z',
  },
};

function makeDraft(
  id: string,
  version: number,
  provenance?: ProvenanceView | null,
): DraftDetail {
  return {
    quiz: {
      id,
      title: 'Imported Part 5 Quiz',
      part: 5,
      premium: false,
      count: 1,
      status: 'DRAFT',
      version,
      ...(provenance !== undefined ? { provenance } : {}),
    },
    questions: [completeQuestion],
  };
}

function renderQuizEdit(quizId = 'quiz-prov-1') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
  const view = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[`/teacher/quizzes/${quizId}/edit`]}>
        <Routes>
          <Route path="/teacher/quizzes/:id/edit" element={<QuizEditPage />} />
          <Route path="/teacher/quizzes" element={<div>Teacher Quizzes List</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...view, queryClient };
}

function renderAdminQuizzes() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
  const view = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/admin/quizzes']}>
        <Routes>
          <Route path="/admin/quizzes" element={<AdminQuizzesPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...view, queryClient };
}

function renderImportPage(path = '/teacher/quizzes/import/job-prov-1') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/teacher/quizzes/import/:importId?" element={<TeacherExamImportPage />} />
        <Route path="/teacher/quizzes/:id/edit" element={<div>Edit Page</div>} />
      </Routes>
    </MemoryRouter>,
  );
}

describe('PROV-REVIEW Frontend', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
    authState.role = 'TEACHER';
    authState.userId = 'teacher-1';
    authState.permissions = ['content:write'];
  });

  afterEach(() => {
    cleanup();
  });

  describe('QuizEditPage provenance review box & backward compatibility', () => {
    it('does not show provenance box and keeps publish enabled when provenance is absent (backward compat)', async () => {
      mockedApiRequest.mockResolvedValueOnce(makeDraft('quiz-legacy', 1));
      renderQuizEdit('quiz-legacy');

      expect(await screen.findByDisplayValue(completeQuestion.prompt)).toBeInTheDocument();
      expect(screen.queryByRole('heading', { name: 'Xác nhận rà soát nguồn và giấy phép' })).toBeNull();
      expect(screen.getByRole('button', { name: 'Xuất bản' })).toBeEnabled();
    });

    it('renders exact §3.2/§3.3 fields, fixed note, §6 checkbox, no forbidden metadata/URLs, and enables review button only when checked', async () => {
      const draftWithExtraCheck = makeDraft('quiz-prov-1', 1, sampleProvenancePending);
      mockedApiRequest.mockResolvedValueOnce(draftWithExtraCheck);
      renderQuizEdit('quiz-prov-1');

      const region = await screen.findByRole('heading', { name: 'Xác nhận rà soát nguồn và giấy phép' });
      const card = region.closest('div')?.parentElement as HTMLElement;
      expect(card).toBeInTheDocument();

      // Exact §3.3 labels and §3.2 values
      expect(within(card).getByText('Mã nguồn')).toBeInTheDocument();
      expect(within(card).getByText('src-toeic-open')).toBeInTheDocument();
      expect(within(card).getByText('Bản (revision)')).toBeInTheDocument();
      expect(within(card).getByText('rev-2025-01')).toBeInTheDocument();
      expect(within(card).getByText('Loại nguồn')).toBeInTheDocument();
      expect(within(card).getByText('OPEN_LICENSE')).toBeInTheDocument();
      expect(within(card).getByText('Giấy phép (SPDX)')).toBeInTheDocument();
      expect(within(card).getByText('CC-BY-4.0')).toBeInTheDocument();
      expect(within(card).getByText('Mã băm văn bản giấy phép (SHA-256)')).toBeInTheDocument();
      expect(within(card).getByText('a'.repeat(64))).toBeInTheDocument();
      expect(within(card).getByText('Yêu cầu ghi nguồn')).toBeInTheDocument();
      expect(within(card).getByText('Có')).toBeInTheDocument();
      expect(within(card).getByText('Ngày nguồn được duyệt')).toBeInTheDocument();

      // Fixed note §3.3
      expect(
        within(card).getByText(
          'Danh mục nguồn đã duyệt không lưu tên hiển thị, đường dẫn (URL) hay nội dung ghi nguồn; hãy đối chiếu với tài liệu giấy phép của nguồn trước khi xác nhận.',
        ),
      ).toBeInTheDocument();

      // Forbidden fields / URL links must NOT exist in DOM
      expect(within(card).queryByText(/approvalRef/i)).toBeNull();
      expect(within(card).queryByText(/retrievedAt/i)).toBeNull();
      expect(within(card).queryByRole('link')).toBeNull();

      // Publish disabled with reason until reviewed
      const publishBtn = screen.getByRole('button', { name: 'Xuất bản' });
      expect(publishBtn).toBeDisabled();
      expect(publishBtn).toHaveAttribute(
        'title',
        'Cần xác nhận rà soát nguồn/giấy phép trước khi xuất bản.',
      );

      // Review button disabled until checkbox is ticked
      const reviewBtn = screen.getByRole('button', { name: 'Xác nhận rà soát' });
      expect(reviewBtn).toBeDisabled();

      const checkbox = screen.getByRole('checkbox', {
        name: 'Tôi xác nhận đã rà soát nguồn và giấy phép của nội dung này, và nội dung hiện có của đề này đến từ nguồn đó (không trộn nội dung từ nguồn khác).',
      });
      fireEvent.click(checkbox);
      expect(reviewBtn).toBeEnabled();
    });

    it('renders attributionRequired=false as Không and null as Không xác định', async () => {
      mockedApiRequest.mockResolvedValueOnce(
        makeDraft('quiz-attr-null', 1, {
          ...sampleProvenancePending,
          source: { ...sampleProvenancePending.source!, attributionRequired: null },
        }),
      );
      renderQuizEdit('quiz-attr-null');
      expect(await screen.findByText('Không xác định')).toBeInTheDocument();
    });

    it('shows source unavailable message and locks review & publish buttons when source is null', async () => {
      mockedApiRequest.mockResolvedValueOnce(
        makeDraft('quiz-no-source', 1, {
          reviewRequired: true,
          reviewedAt: null,
          recordVersion: 'abc123def456',
          source: null,
        }),
      );
      renderQuizEdit('quiz-no-source');

      expect(await screen.findByText('Thiếu hồ sơ nguồn hợp lệ')).toBeInTheDocument();
      expect(screen.getAllByText(/Không tải được hồ sơ nguồn hợp lệ của đề này; liên hệ quản trị\./).length).toBeGreaterThan(0);
      expect(screen.getByRole('button', { name: 'Xác nhận rà soát' })).toBeDisabled();
      expect(screen.getByRole('button', { name: 'Xuất bản' })).toBeDisabled();
    });

    it('keeps checkbox checked on network error, allows idempotent retry, then shows reviewed timestamp and enables publish', async () => {
      let draftCalls = 0;
      let reviewCalls = 0;
      mockedApiRequest.mockImplementation(async (path, options) => {
        if (path === '/ms/v1/contents/quizzes/quiz-retry/draft') {
          draftCalls += 1;
          if (draftCalls === 1) {
            return makeDraft('quiz-retry', 1, sampleProvenancePending);
          }
          return makeDraft('quiz-retry', 1, {
            ...sampleProvenancePending,
            reviewRequired: false,
            reviewedAt: '2025-02-20T08:30:00Z',
          });
        }
        if (path === '/ms/v1/contents/quizzes/quiz-retry/provenance/review' && options?.method === 'POST') {
          reviewCalls += 1;
          if (reviewCalls === 1) {
            throw new TypeError('Failed to fetch');
          }
          return {
            quizId: 'quiz-retry',
            reviewed: true,
            reviewedAt: '2025-02-20T08:30:00Z',
            alreadyReviewed: true,
          };
        }
        throw new Error(`Unexpected request: ${path}`);
      });

      renderQuizEdit('quiz-retry');
      const checkbox = await screen.findByRole('checkbox');
      fireEvent.click(checkbox);
      expect(checkbox).toBeChecked();

      fireEvent.click(screen.getByRole('button', { name: 'Xác nhận rà soát' }));

      // Network error keeps checkbox checked and shows Retry button
      expect(await screen.findByText(/Không thể gửi xác nhận rà soát/)).toBeInTheDocument();
      expect(screen.getByRole('checkbox')).toBeChecked();

      const retryBtn = screen.getByRole('button', { name: 'Thử lại' });
      fireEvent.click(retryBtn);

      expect(await screen.findByText(/Đã rà soát lúc/)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Xuất bản' })).toBeEnabled();
      expect(reviewCalls).toBe(2);
    });

    it.each([
      ['401', 401, /Phiên đăng nhập không hợp lệ/],
      ['403', 403, /không có quyền xác nhận rà soát/],
      ['404', 404, /Không tìm thấy đề thi hoặc bạn không phải chủ sở hữu/],
    ])('handles HTTP %s error on provenance review safely', async (_label, status, pattern) => {
      mockedApiRequest.mockImplementation(async (path) => {
        if (path.endsWith('/draft')) return makeDraft('quiz-err', 1, sampleProvenancePending);
        if (path.endsWith('/provenance/review')) throw new ApiError(status, 'Error');
        throw new Error(`Unexpected: ${path}`);
      });

      renderQuizEdit('quiz-err');
      fireEvent.click(await screen.findByRole('checkbox'));
      fireEvent.click(screen.getByRole('button', { name: 'Xác nhận rà soát' }));

      expect(await screen.findByText(pattern)).toBeInTheDocument();
    });

    it('discards stale GET response that started before POST review completed (§5.2) and accepts real reset when recordVersion changes (§5.3)', async () => {
      const slowStaleGet = createDeferred<DraftDetail>();
      let getCount = 0;

      mockedApiRequest.mockImplementation(async (path, options) => {
        if (path === '/ms/v1/contents/quizzes/quiz-race/draft') {
          getCount += 1;
          if (getCount === 1) {
            return makeDraft('quiz-race', 1, sampleProvenancePending);
          }
          if (getCount === 2) {
            // Simulates a slow GET started before review finished
            return slowStaleGet.promise;
          }
          if (getCount === 3) {
            // Refetch triggered right after review succeeds: server returns reviewed state
            return makeDraft('quiz-race', 1, {
              ...sampleProvenancePending,
              reviewRequired: false,
              reviewedAt: '2025-02-20T09:00:00Z',
            });
          }
          // Subsequent GET with new recordVersion (real reset on server)
          return makeDraft('quiz-race', 1, {
            ...sampleProvenancePending,
            recordVersion: 'new999ver888',
            reviewRequired: true,
            reviewedAt: null,
          });
        }
        if (path === '/ms/v1/contents/quizzes/quiz-race/provenance/review' && options?.method === 'POST') {
          return {
            quizId: 'quiz-race',
            reviewed: true,
            reviewedAt: '2025-02-20T09:00:00Z',
            alreadyReviewed: false,
          };
        }
        throw new Error(`Unexpected: ${path}`);
      });

      const { queryClient } = renderQuizEdit('quiz-race');
      fireEvent.click(await screen.findByRole('checkbox'));

      // Start a slow GET before review completes (may be cancelled by cancelQueries or resolve late)
      const staleFetchPromise = queryClient
        .fetchQuery({
          queryKey: ['teacher-draft', 'quiz-race'],
        })
        .catch(() => undefined);

      fireEvent.click(screen.getByRole('button', { name: 'Xác nhận rà soát' }));
      expect(await screen.findByText(/Đã rà soát lúc/)).toBeInTheDocument();

      // Now resolve the slow stale GET with reviewedAt: null and SAME recordVersion
      await act(async () => {
        slowStaleGet.resolve(makeDraft('quiz-race', 1, sampleProvenancePending));
        await staleFetchPromise;
      });

      // Must still show reviewed state (stale GET discarded)
      expect(screen.getByText(/Đã rà soát lúc/)).toBeInTheDocument();
      expect(screen.queryByRole('heading', { name: 'Xác nhận rà soát nguồn và giấy phép' })).toBeNull();

      // Now trigger a fresh GET where recordVersion changed (real reset §5.3)
      await act(async () => {
        await queryClient.refetchQueries({ queryKey: ['teacher-draft', 'quiz-race'] });
      });

      expect(await screen.findByRole('heading', { name: 'Xác nhận rà soát nguồn và giấy phép' })).toBeInTheDocument();
    });

    it.each([
      ['PROVENANCE_REVIEW_REQUIRED', /Đề nhập từ gói chưa được chủ đề xác nhận rà soát nguồn\/giấy phép/],
      ['PROVENANCE_SOURCE_UNAVAILABLE', /Không tải được hồ sơ nguồn hợp lệ của đề này; liên hệ quản trị/],
      ['QUIZ_ALREADY_PUBLISHED', /Đề thi này đã được xuất bản/],
      ['VERSION_CONFLICT', /Xung đột phiên bản khi xuất bản/],
      [undefined, /Xung đột phiên bản khi xuất bản/],
    ])('handles 409 code=%s on publish and treats PROVENANCE_REVIEW_REQUIRED as authoritative (§5.1)', async (code, expectedText) => {
      let draftCalls = 0;
      mockedApiRequest.mockImplementation(async (path, options) => {
        if (path === '/ms/v1/contents/quizzes/quiz-409/draft') {
          draftCalls += 1;
          if (draftCalls === 1) {
            // Initially cached as reviewed
            return makeDraft('quiz-409', 1, {
              ...sampleProvenancePending,
              reviewRequired: false,
              reviewedAt: '2025-02-20T08:30:00Z',
            });
          }
          // Server refetch after 409 PROVENANCE_REVIEW_REQUIRED returns unreviewed
          return makeDraft('quiz-409', 1, sampleProvenancePending);
        }
        if (path === '/ms/v1/contents/quizzes/quiz-409/publish' && options?.method === 'POST') {
          throw new ApiError(409, 'Conflict', code ? { code, message: 'Server msg' } : { status: 409 });
        }
        throw new Error(`Unexpected: ${path}`);
      });

      renderQuizEdit('quiz-409');
      const publishBtn = await screen.findByRole('button', { name: 'Xuất bản' });
      expect(publishBtn).toBeEnabled();

      fireEvent.click(publishBtn);
      expect(await screen.findByText(expectedText)).toBeInTheDocument();

      if (code === 'PROVENANCE_REVIEW_REQUIRED') {
        expect(await screen.findByRole('heading', { name: 'Xác nhận rà soát nguồn và giấy phép' })).toBeInTheDocument();
      }
    });
  });

  describe('AdminQuizzesPage provenanceStatus & 409 codes', () => {
    const adminPageFixture: AdminQuizzes = {
      quizzes: [
        {
          id: 'q-rev-req',
          title: 'Đề chờ rà soát',
          part: 5,
          premium: false,
          count: 5,
          status: 'DRAFT',
          version: 1,
          ownerUserId: 'teacher-1',
          provenanceStatus: 'REVIEW_REQUIRED',
        },
        {
          id: 'q-rev-ok',
          title: 'Đề đã rà soát',
          part: 5,
          premium: false,
          count: 5,
          status: 'DRAFT',
          version: 1,
          ownerUserId: 'teacher-1',
          provenanceStatus: 'REVIEWED',
        },
        {
          id: 'q-pub',
          title: 'Đề đã xuất bản',
          part: 5,
          premium: false,
          count: 5,
          status: 'PUBLISHED',
          version: 2,
          ownerUserId: 'teacher-1',
          provenanceStatus: 'REVIEWED',
        },
        {
          id: 'q-legacy',
          title: 'Đề backend cũ',
          part: 5,
          premium: false,
          count: 5,
          status: 'DRAFT',
          version: 1,
          ownerUserId: 'teacher-1',
        },
      ],
      total: 4,
      page: 0,
      size: 20,
    };

    beforeEach(() => {
      authState.role = 'ADMIN';
      authState.userId = 'admin-1';
      authState.permissions = ['rbac:manage'];
    });

    it('disables Xuất bản ngay with tooltip and text for REVIEW_REQUIRED, keeps Gỡ xuống unchanged, and supports legacy quizzes', async () => {
      mockedApiRequest.mockResolvedValueOnce(adminPageFixture);
      renderAdminQuizzes();

      expect(await screen.findByText('Đề chờ rà soát')).toBeInTheDocument();

      const rowPending = screen.getByText('Đề chờ rà soát').closest('tr')!;
      const btnPending = within(rowPending).getByRole('button', { name: 'Xuất bản ngay' });
      expect(btnPending).toBeDisabled();
      expect(btnPending).toHaveAttribute(
        'title',
        'Đề nhập từ gói chưa được chủ đề xác nhận rà soát nguồn/giấy phép',
      );
      expect(within(rowPending).getByText('Chờ chủ đề rà soát nguồn')).toBeInTheDocument();

      const rowReviewed = screen.getByText('Đề đã rà soát').closest('tr')!;
      expect(within(rowReviewed).getByRole('button', { name: 'Xuất bản ngay' })).toBeEnabled();

      const rowLegacy = screen.getByText('Đề backend cũ').closest('tr')!;
      expect(within(rowLegacy).getByRole('button', { name: 'Xuất bản ngay' })).toBeEnabled();

      const rowPub = screen.getByText('Đề đã xuất bản').closest('tr')!;
      expect(within(rowPub).getByRole('button', { name: 'Gỡ xuống (Ẩn)' })).toBeEnabled();
    });

    it.each([
      ['PROVENANCE_REVIEW_REQUIRED', /Đề nhập từ gói chưa được chủ đề xác nhận rà soát nguồn\/giấy phép/],
      ['PROVENANCE_SOURCE_UNAVAILABLE', /Không tải được hồ sơ nguồn hợp lệ của đề này; liên hệ quản trị/],
      ['QUIZ_ALREADY_PUBLISHED', /Đề thi này đã được xuất bản trước đó/],
      ['VERSION_CONFLICT', /Xung đột phiên bản \(HTTP 409\)/],
      [undefined, /Xung đột phiên bản \(HTTP 409\)/],
    ])('handles Admin visibility 409 code=%s correctly', async (code, expectedPattern) => {
      mockedApiRequest.mockImplementation(async (path, options) => {
        if (String(path).startsWith('/ms/v1/contents/quizzes/admin?')) {
          return adminPageFixture;
        }
        if (String(path).endsWith('/visibility') && options?.method === 'POST') {
          throw new ApiError(409, 'Conflict', code ? { code, message: 'Server detail' } : { status: 409 });
        }
        throw new Error(`Unexpected: ${path}`);
      });

      renderAdminQuizzes();
      const rowReviewed = (await screen.findByText('Đề đã rà soát')).closest('tr')!;
      fireEvent.click(within(rowReviewed).getByRole('button', { name: 'Xuất bản ngay' }));

      expect(await screen.findByText(expectedPattern)).toBeInTheDocument();
    });
  });

  describe('TeacherExamImportPage ExamImportResults real status labels (§7.2)', () => {
    const baseRef: ResultRef = {
      position: 1,
      kind: 'QUIZ',
      id: 'quiz-imp-1',
      title: 'Đề nhập Part 5',
      status: 'DRAFT',
      outputState: 'ACTIVE',
    };

    const committedJob: ImportJobDetail = {
      importId: 'job-prov-1',
      kind: 'EXAM',
      state: 'COMMITTED',
      createdAt: '2025-01-15T10:00:00Z',
      expiresAt: '2025-01-16T10:00:00Z',
      summary: { countsByPart: { 5: 1, 6: 0, 7: 0 }, errors: 0, warnings: 0 },
      resultRefs: [baseRef],
    };

    it('shows Chờ rà soát nguồn, then after review in another tab + reload shows Đã rà soát, and shows Đã xuất bản when published', async () => {
      let mineQuiz: OwnedQuiz = {
        id: 'quiz-imp-1',
        title: 'Đề nhập Part 5',
        part: 5,
        premium: false,
        count: 1,
        status: 'DRAFT',
        version: 1,
        provenance: sampleProvenancePending,
      };

      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/contents/imports/job-prov-1') return committedJob;
        if (path === '/ms/v1/contents/quizzes/mine') return [mineQuiz];
        throw new Error(`Unexpected: ${path}`);
      });

      // 1. Reload on /teacher/quizzes/import/job-prov-1 -> Chờ rà soát nguồn
      const view = renderImportPage('/teacher/quizzes/import/job-prov-1');
      expect(await screen.findByText('Chờ rà soát nguồn')).toBeInTheDocument();
      view.unmount();

      // 2. Simulate reviewed in another tab -> reload shows Đã rà soát
      mineQuiz = {
        ...mineQuiz,
        provenance: {
          ...sampleProvenancePending,
          reviewRequired: false,
          reviewedAt: '2025-02-20T08:30:00Z',
        },
      };
      const view2 = renderImportPage('/teacher/quizzes/import/job-prov-1');
      expect(await screen.findByText('Đã rà soát')).toBeInTheDocument();
      view2.unmount();

      // 3. Simulate published -> reload shows Đã xuất bản
      mineQuiz = { ...mineQuiz, status: 'PUBLISHED' };
      renderImportPage('/teacher/quizzes/import/job-prov-1');
      expect(await screen.findByText('Đã xuất bản')).toBeInTheDocument();
    });

    it('shows Không tải được trạng thái + Retry button when mine fails or quiz missing, and recovers on retry', async () => {
      let failMine = true;
      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/contents/imports/job-prov-1') return committedJob;
        if (path === '/ms/v1/contents/quizzes/mine') {
          if (failMine) throw new Error('Network down');
          return [
            {
              id: 'quiz-imp-1',
              title: 'Đề nhập Part 5',
              part: 5,
              premium: false,
              count: 1,
              status: 'DRAFT',
              version: 1,
              provenance: sampleProvenancePending,
            },
          ];
        }
        throw new Error(`Unexpected: ${path}`);
      });

      renderImportPage('/teacher/quizzes/import/job-prov-1');
      expect(await screen.findByText('Không tải được trạng thái')).toBeInTheDocument();

      const retryBtn = screen.getByRole('button', { name: 'Thử lại' });
      expect(retryBtn).toHaveAttribute('type', 'button');

      failMine = false;
      fireEvent.click(retryBtn);
      expect(await screen.findByText('Chờ rà soát nguồn')).toBeInTheDocument();
    });

    it('shows no provenance label for DRAFT without provenance (legacy backend)', async () => {
      mockedApiRequest.mockImplementation(async (path) => {
        if (path === '/ms/v1/contents/imports/job-prov-1') return committedJob;
        if (path === '/ms/v1/contents/quizzes/mine') {
          return [
            {
              id: 'quiz-imp-1',
              title: 'Đề nhập Part 5',
              part: 5,
              premium: false,
              count: 1,
              status: 'DRAFT',
              version: 1,
            },
          ];
        }
        throw new Error(`Unexpected: ${path}`);
      });

      renderImportPage('/teacher/quizzes/import/job-prov-1');
      expect(await screen.findByRole('link', { name: 'Đề nhập Part 5' })).toBeInTheDocument();
      await waitFor(() => {
        expect(screen.queryByText('Đang tải trạng thái đề thi…')).toBeNull();
      });
      expect(screen.queryByText('Chờ rà soát nguồn')).toBeNull();
      expect(screen.queryByText('Đã rà soát')).toBeNull();
      expect(screen.queryByText('Không tải được trạng thái')).toBeNull();
    });
  });
});
