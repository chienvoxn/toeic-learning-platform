import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { AdminUsersPage } from '@/pages/admin/AdminUsersPage';

afterEach(() => vi.unstubAllGlobals());

it('selects LEARNER via PUT and removes TEACHER from the refreshed directory row', async () => {
  const directory = '/ms/v1/identity/admin/users';
  const userId = 'a9600ddc-d4e5-426d-ab9b-163ceb89e0f6';
  let roles = ['LEARNER', 'TEACHER'];
  const fetchMock = vi.fn(async (url: string, options: RequestInit) => {
    if (url === `${directory}/${userId}/roles`) {
      if (options.method === 'PUT' && options.body === JSON.stringify({ role: 'LEARNER' })) {
        roles = ['LEARNER'];
      }
      return Response.json({ roles, permissions: [] });
    }
    if (url.startsWith(`${directory}?`)) {
      return Response.json({
        users: [{ userId, displayName: 'Teacher User', email: 'teacher@example.test', roles }],
        total: 1,
        page: 0,
        size: 20,
      });
    }
    throw new Error(`Unexpected request: ${url}`);
  });
  vi.stubGlobal('fetch', fetchMock);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <AdminUsersPage />
    </QueryClientProvider>
  );

  const row = await screen.findByRole('row', { name: /Teacher User/i });
  expect(within(row).getByText('TEACHER')).toBeInTheDocument();
  fireEvent.click(within(row).getByRole('button', { name: /Phân vai trò/i }));
  const dialog = screen.getByRole('dialog');
  fireEvent.click(within(dialog).getByRole('radio', { name: /Học viên \(LEARNER\)/i }));
  fireEvent.click(within(dialog).getByRole('button', { name: /Xác nhận.*LEARNER/i }));

  await screen.findByText('Cập nhật quyền thành công');
  expect(fetchMock).toHaveBeenCalledWith(`${directory}/${userId}/roles`, expect.objectContaining({
    method: 'PUT',
    body: JSON.stringify({ role: 'LEARNER' }),
  }));
  await waitFor(() => {
    const updatedRow = screen.getByRole('row', { name: /Teacher User/i });
    expect(within(updatedRow).getByText('LEARNER')).toBeInTheDocument();
    expect(within(updatedRow).queryByText('TEACHER')).not.toBeInTheDocument();
  });
});
