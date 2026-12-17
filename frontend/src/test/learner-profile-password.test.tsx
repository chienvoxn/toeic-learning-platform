import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { ProfilePage } from '@/pages/learner/ProfilePage';

vi.mock('@/features/auth/AuthContext', () => ({
  useAuth: () => ({ user: null, roles: [], permissions: [] }),
}));

afterEach(() => vi.unstubAllGlobals());

it.each([
  [200, { 'Content-Length': '0' }],
  [204, {}],
] as const)('confirms the password change after an empty HTTP %i response', async (status, headers) => {
  const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status, headers }));
  vi.stubGlobal('fetch', fetchMock);
  render(<ProfilePage />);

  fireEvent.click(screen.getByRole('tab', { name: 'Đổi mật khẩu' }));
  fireEvent.change(screen.getByLabelText('Mật khẩu hiện tại'), { target: { value: 'old-password' } });
  fireEvent.change(screen.getByLabelText(/Mật khẩu mới \(/), { target: { value: 'new-password' } });
  fireEvent.change(screen.getByLabelText('Xác nhận mật khẩu mới'), { target: { value: 'new-password' } });
  fireEvent.click(screen.getByRole('button', { name: 'Cập nhật mật khẩu' }));

  expect(await screen.findByText('Đổi mật khẩu thành công')).toBeVisible();
  expect(screen.getByLabelText('Mật khẩu hiện tại')).toHaveValue('');
  expect(fetchMock).toHaveBeenCalledWith('/ms/v1/identity/me/password', expect.objectContaining({
    method: 'POST',
    body: JSON.stringify({ currentPassword: 'old-password', newPassword: 'new-password' }),
  }));
});
