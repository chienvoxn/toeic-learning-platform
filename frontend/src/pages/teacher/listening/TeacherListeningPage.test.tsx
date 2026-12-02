import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { setAuthToken } from '@/lib/api-client';
import type { LessonDetail } from '@/types/listening';
import { TeacherListeningPage } from './TeacherListeningPage';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({ user: { userId: 'teacher' } }),
}));

const mine = '/ms/v1/contents/listening/lessons/mine';
const privateDrafts = `${mine}?scope=PRIVATE&status=DRAFT&page=0`;
const catalogDrafts = `${mine}?scope=CATALOG&status=DRAFT&page=0`;
const privatePublished = `${mine}?scope=PRIVATE&status=PUBLISHED&page=0`;
const draft: LessonDetail = {
  id: 'catalog-draft', scope: 'CATALOG', status: 'DRAFT', title: 'Bản nháp thư viện',
  description: null, topic: 'OFFICE', level: 'BEGINNER', source: { type: 'YOUTUBE' },
  transcript: { available: false, segmentCount: 0 }, linkedQuiz: null, isOwner: true, version: 1,
  createdAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-01T00:00:00Z', publishedAt: null,
};
const personal: LessonDetail = {
  ...draft, id: 'personal', scope: 'PRIVATE', status: 'PUBLISHED', title: 'Bài nghe cá nhân',
  publishedAt: draft.createdAt,
};
const fetchMock = vi.fn<typeof fetch>();

function mockMine(responses: Record<string, LessonDetail[]>) {
  fetchMock.mockImplementation(async (url) => {
    const items = responses[String(url)];
    if (!items) return new Response(null, { status: 404 });
    return new Response(JSON.stringify({ items, total: items.length, page: 0, size: 20 }), {
      headers: { 'Content-Type': 'application/json' },
    });
  });
}

function renderPage() {
  render(<MemoryRouter><TeacherListeningPage /></MemoryRouter>);
}

beforeEach(() => {
  vi.useRealTimers();
  fetchMock.mockReset();
  setAuthToken('teacher-session');
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  setAuthToken(null);
  vi.unstubAllGlobals();
});

it('mặc định gọi PRIVATE, hiển thị nháp khi chuyển sang CATALOG và trở lại danh sách PRIVATE', async () => {
  mockMine({ [privateDrafts]: [], [catalogDrafts]: [draft], [privatePublished]: [personal] });
  renderPage();
  const empty = 'Chưa có bài nghe ở trạng thái này';
  await waitFor(() => expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([privateDrafts]));
  expect(await screen.findByText(empty)).toBeInTheDocument();
  const scope = screen.getByRole('combobox', { name: 'Phạm vi bài nghe' });
  expect(scope).toHaveValue('PRIVATE');

  fireEvent.change(scope, { target: { value: 'CATALOG' } });
  expect(screen.getByRole('tab', { name: 'Nháp', selected: true })).toBeInTheDocument();
  const panel = screen.getByRole('tabpanel', { name: 'Nháp' });
  expect(await within(panel).findByRole('heading', { name: draft.title })).toBeInTheDocument();
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([privateDrafts, catalogDrafts]);

  fireEvent.change(scope, { target: { value: 'PRIVATE' } });
  expect(await screen.findByText(empty)).toBeInTheDocument();
  expect(screen.queryByRole('heading', { name: draft.title })).toBeNull();
  await waitFor(() => expect(fetchMock.mock.lastCall?.[0]).toBe(privateDrafts));
  fireEvent.keyDown(screen.getByRole('tab', { name: 'Đã xuất bản' }), { key: 'Enter' });
  expect(await screen.findByRole('heading', { name: personal.title })).toBeInTheDocument();
  expect(fetchMock.mock.lastCall?.[0]).toBe(privatePublished);
});

it('hiển thị thông báo rỗng trong tab Nháp khi API trả danh sách CATALOG trống', async () => {
  mockMine({ [privateDrafts]: [], [catalogDrafts]: [] });
  renderPage();
  const empty = 'Chưa có bài nghe ở trạng thái này';
  await screen.findByText(empty);
  fireEvent.change(screen.getByRole('combobox', { name: 'Phạm vi bài nghe' }), { target: { value: 'CATALOG' } });
  const panel = screen.getByRole('tabpanel', { name: 'Nháp' });
  expect(await within(panel).findByText(empty)).toBeInTheDocument();
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([privateDrafts, catalogDrafts]);
});
