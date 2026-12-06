import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import {
  DraftDetail,
  ProvenanceSourceMetadata,
  ProvenanceView,
  QuestionInput,
} from '@/types/quiz';
import { QuizEditPage } from '@/pages/teacher/QuizEditPage';

vi.mock('@/lib/api-client', async () => {
  const actual = await vi.importActual<typeof import('@/lib/api-client')>('@/lib/api-client');
  return {
    ...actual,
    apiRequest: vi.fn(),
  };
});

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({
    user: {
      userId: 'teacher-1',
      email: 'teacher@toeic.vn',
      displayName: 'Teacher',
      role: 'TEACHER',
      roles: ['TEACHER'],
    },
    roles: ['TEACHER'],
    permissions: ['content:write'],
    isAuthenticated: true,
    isLoading: false,
    hasRole: (r: string) => r === 'TEACHER',
    hasPermission: (p: string) => p === 'content:write',
    logout: vi.fn(),
  }),
}));

const completeQuestion: QuestionInput = {
  prompt: 'The manager ____ the report before the meeting.',
  a: 'review',
  b: 'reviewed',
  c: 'reviewing',
  d: 'reviews',
  answer: 'B',
  explanation: 'Thì quá khứ đơn phù hợp với mốc thời gian trước cuộc họp.',
};

const baseSource = {
  sourceId: 'src-toeic-open',
  revision: 'rev-2025-01',
  kind: 'OPEN_LICENSE',
  licenseSpdx: 'CC-BY-4.0',
  licenseTextSha256: 'b'.repeat(64),
  attributionRequired: true as boolean | null,
  approvedAt: '2025-01-15T10:00:00Z',
};

const fullMetadata: ProvenanceSourceMetadata = {
  name: 'Open TOEIC Reading Corpus',
  url: 'https://corpus.example.org/toeic/rev-2025-01',
  retrievedAt: '2024-09-03T04:20:00Z',
  attributionText: 'Open TOEIC Contributors (2024), CC BY 4.0',
};

function makeDraft(provenance: ProvenanceView): DraftDetail {
  return {
    quiz: {
      id: 'quiz-meta-1',
      title: 'Imported Source Metadata Quiz',
      part: 5,
      premium: false,
      count: 1,
      status: 'DRAFT',
      version: 1,
      provenance,
    },
    questions: [completeQuestion],
  };
}

function renderQuizEdit(quizId = 'quiz-meta-1') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[`/teacher/quizzes/${quizId}/edit`]}>
        <Routes>
          <Route path="/teacher/quizzes/:id/edit" element={<QuizEditPage />} />
          <Route path="/teacher/quizzes" element={<div>Teacher Quizzes List</div>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function formatExpectedDateTime(iso: string): string {
  return new Date(iso).toLocaleString('vi-VN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

describe('SOURCE-REGISTRY Frontend — QuizEditPage provenance source metadata', () => {
  const mockedApiRequest = vi.mocked(apiRequest);

  beforeEach(() => {
    vi.clearAllMocks();
  });

  afterEach(() => {
    cleanup();
  });

  it('F1: renders all 4 metadata fields alongside existing provenance fields when metadata is present', async () => {
    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-v1',
        source: {
          ...baseSource,
          metadata: fullMetadata,
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;
    expect(card).toBeInTheDocument();

    // Existing fields preserved
    expect(within(card).getByText('Mã nguồn')).toBeInTheDocument();
    expect(within(card).getByText('src-toeic-open')).toBeInTheDocument();
    expect(within(card).getByText('Bản (revision)')).toBeInTheDocument();
    expect(within(card).getByText('rev-2025-01')).toBeInTheDocument();
    expect(within(card).getByText('Loại nguồn')).toBeInTheDocument();
    expect(within(card).getByText('OPEN_LICENSE')).toBeInTheDocument();
    expect(within(card).getByText('Giấy phép (SPDX)')).toBeInTheDocument();
    expect(within(card).getByText('CC-BY-4.0')).toBeInTheDocument();
    expect(within(card).getByText('Mã băm văn bản giấy phép (SHA-256)')).toBeInTheDocument();
    expect(within(card).getByText('b'.repeat(64))).toBeInTheDocument();
    expect(within(card).getByText('Yêu cầu ghi nguồn')).toBeInTheDocument();
    expect(within(card).getByText('Có')).toBeInTheDocument();
    expect(within(card).getByText('Ngày nguồn được duyệt')).toBeInTheDocument();

    // New 4 metadata fields
    expect(within(card).getByText('Tên nguồn')).toBeInTheDocument();
    expect(within(card).getByText('Open TOEIC Reading Corpus')).toBeInTheDocument();
    expect(within(card).getByText('Đường dẫn nguồn')).toBeInTheDocument();
    expect(within(card).getByText('Thời điểm thu thập')).toBeInTheDocument();
    expect(within(card).getByText('Nội dung ghi công')).toBeInTheDocument();
    expect(
      within(card).getByText('Open TOEIC Contributors (2024), CC BY 4.0'),
    ).toBeInTheDocument();

    // Must not show legacy missing-metadata message or missing-attribution warning
    expect(within(card).queryByText('Metadata nguồn chưa được ghi nhận')).toBeNull();
    expect(
      within(card).queryByText('Nguồn yêu cầu ghi công nhưng chưa có nội dung ghi công'),
    ).toBeNull();
  });

  it.each([
    ['omitted (undefined)', undefined],
    ['explicit null', null],
  ])(
    'F2: handles legacy payload when metadata is %s without errors and shows unrecorded message',
    async (_label, metadataValue) => {
      const source =
        metadataValue === undefined
          ? { ...baseSource, attributionRequired: false }
          : { ...baseSource, attributionRequired: false, metadata: null };

      mockedApiRequest.mockResolvedValueOnce(
        makeDraft({
          reviewRequired: true,
          reviewedAt: null,
          recordVersion: 'rec-legacy',
          source,
        }),
      );

      renderQuizEdit();

      const heading = await screen.findByRole('heading', {
        name: 'Xác nhận rà soát nguồn và giấy phép',
      });
      const card = heading.closest('div')?.parentElement as HTMLElement;

      expect(within(card).getByText('Metadata nguồn chưa được ghi nhận')).toBeInTheDocument();
      expect(within(card).queryByText('Tên nguồn')).toBeNull();
      expect(within(card).queryByText('Đường dẫn nguồn')).toBeNull();
      expect(within(card).queryByText('Thời điểm thu thập')).toBeNull();
      expect(within(card).queryByText('Nội dung ghi công')).toBeNull();
      expect(within(card).queryByRole('link')).toBeNull();
    },
  );

  it('F3: renders HTML/script payloads in attributionText and name as plain escaped text', async () => {
    const maliciousAttribution =
      '<script>alert("xss")</script><img src=x onerror=alert(1)> © Open TOEIC';
    const maliciousName = '<b>Open TOEIC</b> <script>window.__xss=1</script>';

    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-xss',
        source: {
          ...baseSource,
          metadata: {
            ...fullMetadata,
            name: maliciousName,
            attributionText: maliciousAttribution,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    expect(within(card).getByText(maliciousAttribution)).toBeInTheDocument();
    expect(within(card).getByText(maliciousName)).toBeInTheDocument();
    expect(card.querySelector('script')).toBeNull();
    expect(card.querySelector('img')).toBeNull();
    expect(card.querySelector('b')).toBeNull();
  });

  it.each([
    ['https', 'https://corpus.example.org/toeic/v1?lang=en'],
    ['http', 'http://corpus.example.org/toeic/v1'],
  ])('F4 (safe %s): renders absolute HTTP(S) URL with host as safe external link', async (_scheme, url) => {
    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-url-ok',
        source: {
          ...baseSource,
          metadata: {
            ...fullMetadata,
            url,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    const link = within(card).getByRole('link', { name: url });
    expect(link).toHaveAttribute('href', url);
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
  });

  it.each([
    ['javascript scheme', 'javascript:alert(1)'],
    ['data scheme', 'data:text/html,<script>alert(1)</script>'],
    ['file scheme', 'file:///etc/passwd'],
    ['relative path', '/internal/source/1'],
    ['invalid url', 'not a valid url'],
    ['url with credentials', 'https://user:pass@example.org/secret'],
  ])('F4 (unsafe %s): renders URL as plain text and never as anchor', async (_label, unsafeUrl) => {
    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-url-bad',
        source: {
          ...baseSource,
          metadata: {
            ...fullMetadata,
            url: unsafeUrl,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    expect(within(card).getByText(unsafeUrl)).toBeInTheDocument();
    expect(within(card).queryByRole('link')).toBeNull();
  });

  it('F5: displays approvedAt and retrievedAt under two distinct labels with their own values', async () => {
    const approvedIso = '2025-01-15T10:00:00Z';
    const retrievedIso = '2024-09-03T04:20:00Z';

    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-dates',
        source: {
          ...baseSource,
          approvedAt: approvedIso,
          metadata: {
            ...fullMetadata,
            retrievedAt: retrievedIso,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    const approvedLabel = within(card).getByText('Ngày nguồn được duyệt');
    const retrievedLabel = within(card).getByText('Thời điểm thu thập');
    expect(approvedLabel).not.toBe(retrievedLabel);

    const approvedDd = approvedLabel.parentElement?.querySelector('dd');
    const retrievedDd = retrievedLabel.parentElement?.querySelector('dd');
    const expectedApproved = formatExpectedDateTime(approvedIso);
    const expectedRetrieved = formatExpectedDateTime(retrievedIso);

    expect(expectedApproved).not.toBe(expectedRetrieved);
    expect(approvedDd?.textContent).toBe(expectedApproved);
    expect(retrievedDd?.textContent).toBe(expectedRetrieved);
  });

  it('F5 (null retrievedAt): does not substitute approvedAt when retrievedAt is null', async () => {
    const approvedIso = '2025-01-15T10:00:00Z';

    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-dates-null',
        source: {
          ...baseSource,
          approvedAt: approvedIso,
          metadata: {
            ...fullMetadata,
            retrievedAt: null,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    const approvedDd = within(card).getByText('Ngày nguồn được duyệt').parentElement?.querySelector('dd');
    const retrievedDd = within(card).getByText('Thời điểm thu thập').parentElement?.querySelector('dd');

    expect(approvedDd?.textContent).toBe(formatExpectedDateTime(approvedIso));
    expect(retrievedDd?.textContent).not.toBe(formatExpectedDateTime(approvedIso));
  });

  it.each([
    ['metadata has null attributionText', { ...fullMetadata, attributionText: null }],
    ['metadata has blank attributionText', { ...fullMetadata, attributionText: '   ' }],
    ['metadata is null', null],
  ])(
    'F6: shows warning when attributionRequired=true and %s without auto-filling text',
    async (_label, metadata) => {
      mockedApiRequest.mockResolvedValueOnce(
        makeDraft({
          reviewRequired: true,
          reviewedAt: null,
          recordVersion: 'rec-attr-warn',
          source: {
            ...baseSource,
            attributionRequired: true,
            metadata,
          },
        }),
      );

      renderQuizEdit();

      const heading = await screen.findByRole('heading', {
        name: 'Xác nhận rà soát nguồn và giấy phép',
      });
      const card = heading.closest('div')?.parentElement as HTMLElement;

      expect(
        within(card).getByText('Nguồn yêu cầu ghi công nhưng chưa có nội dung ghi công'),
      ).toBeInTheDocument();
    },
  );

  it('F6 (negative): does not show missing-attribution warning when attributionRequired is false', async () => {
    mockedApiRequest.mockResolvedValueOnce(
      makeDraft({
        reviewRequired: true,
        reviewedAt: null,
        recordVersion: 'rec-attr-no',
        source: {
          ...baseSource,
          attributionRequired: false,
          metadata: {
            ...fullMetadata,
            attributionText: null,
          },
        },
      }),
    );

    renderQuizEdit();

    const heading = await screen.findByRole('heading', {
      name: 'Xác nhận rà soát nguồn và giấy phép',
    });
    const card = heading.closest('div')?.parentElement as HTMLElement;

    expect(
      within(card).queryByText('Nguồn yêu cầu ghi công nhưng chưa có nội dung ghi công'),
    ).toBeNull();
  });
});
