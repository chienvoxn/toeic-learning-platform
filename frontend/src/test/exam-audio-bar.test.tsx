import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { ExamAudioBar } from '@/features/exam/ExamAudioBar';

const mocks = vi.hoisted(() => ({ retry: vi.fn(), evict: vi.fn() }));
vi.mock('@/hooks/useProtectedMediaUrl', () => ({
  useProtectedMediaUrl: (path: string | null) => ({
    url: path ? 'blob:exam-audio' : null,
    status: path ? 'ready' : 'idle',
    retry: mocks.retry,
  }),
}));
vi.mock('@/lib/protected-media', () => ({ evictProtectedMediaEntry: mocks.evict }));

afterEach(() => vi.restoreAllMocks());

it('plays, pauses, seeks, restarts and pauses on tab hide or leaving the group', () => {
  let paused = true;
  const play = vi.spyOn(HTMLMediaElement.prototype, 'play').mockImplementation(function (this: HTMLAudioElement) {
    paused = false;
    fireEvent.play(this);
    return Promise.resolve();
  });
  const pause = vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(function (this: HTMLAudioElement) {
    paused = true;
    fireEvent.pause(this);
  });
  vi.spyOn(HTMLMediaElement.prototype, 'paused', 'get').mockImplementation(() => paused);
  const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible');
  const { container, unmount } = render(<ExamAudioBar path="/media/a" userKey="learner" />);
  const audio = container.querySelector('audio')!;
  const slider = screen.getByRole('slider', { name: 'Vị trí phát audio' });
  expect(slider).toBeDisabled();
  expect(play).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Phát audio' }));
  expect(play).toHaveBeenCalledTimes(1);
  Object.defineProperty(audio, 'duration', { value: 90 });
  fireEvent.durationChange(audio);
  fireEvent.change(slider, { target: { value: '30' } });
  expect(audio.currentTime).toBe(30);
  expect(screen.getByText('0:30 / 1:30')).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: 'Tạm dừng' }));
  expect(pause).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: 'Nghe lại' }));
  expect(audio.currentTime).toBe(0);
  expect(play).toHaveBeenCalledTimes(2);
  visibility.mockReturnValue('hidden');
  fireEvent(document, new Event('visibilitychange'));
  expect(pause).toHaveBeenCalledTimes(2);
  unmount();
  expect(pause).toHaveBeenCalledTimes(3);
});

it('evicts failed protected media and retries', () => {
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue();
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {});
  const { container, unmount } = render(<ExamAudioBar path="/media/a" userKey="learner" />);
  fireEvent.click(screen.getByRole('button', { name: 'Phát audio' }));
  fireEvent.error(container.querySelector('audio')!);
  expect(screen.getByRole('alert')).toHaveTextContent('Không phát được âm thanh');
  fireEvent.click(screen.getByRole('button', { name: 'Tải lại audio' }));
  expect(mocks.evict).toHaveBeenCalledWith('learner', '/media/a');
  expect(mocks.retry).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  unmount();
});
