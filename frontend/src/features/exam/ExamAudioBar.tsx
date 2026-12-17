import { useEffect, useRef, useState } from 'react';
import { Button } from '@/components/atoms/Button';
import { useProtectedMediaUrl } from '@/hooks/useProtectedMediaUrl';
import { evictProtectedMediaEntry } from '@/lib/protected-media';

function formatTime(seconds: number) {
  const whole = Math.floor(seconds);
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
}

export function ExamAudioBar({ path, userKey }: { path: string; userKey: string | null }) {
  const [requested, setRequested] = useState(false);
  const [failed, setFailed] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [duration, setDuration] = useState(0);
  const [position, setPosition] = useState(0);
  const player = useRef<HTMLAudioElement>(null);
  const media = useProtectedMediaUrl(requested ? path : null, { userKey });
  const url = media.url;

  useEffect(() => {
    const element = player.current;
    if (!url || !element) return;
    const pauseWhenHidden = () => {
      if (document.visibilityState === 'hidden') element.pause();
    };
    const pauseOnPageHide = () => element.pause();
    document.addEventListener('visibilitychange', pauseWhenHidden);
    window.addEventListener('pagehide', pauseOnPageHide);
    if (document.visibilityState !== 'hidden') {
      void element.play()?.catch(() => {
        // Playback can require a fresh gesture after the protected fetch.
      });
    }
    return () => {
      document.removeEventListener('visibilitychange', pauseWhenHidden);
      window.removeEventListener('pagehide', pauseOnPageHide);
      element.pause();
    };
  }, [url]);

  function seek(value: number) {
    if (!player.current || !duration) return;
    player.current.currentTime = value;
    setPosition(value);
  }

  function play(element: HTMLAudioElement) {
    void element.play()?.catch((error: unknown) => {
      if (error instanceof DOMException && error.name === 'AbortError') return;
      setFailed(true);
    });
  }

  const error = failed || media.status === 'error';
  return (
    <div data-shortcut-ignore="true" className="min-w-0 space-y-2 rounded-md border border-border bg-background p-2">
      <audio ref={player} src={url ?? undefined} preload="metadata"
        onDurationChange={({ currentTarget }) => {
          setDuration(Number.isFinite(currentTarget.duration) ? currentTarget.duration : 0);
        }}
        onTimeUpdate={({ currentTarget }) => setPosition(currentTarget.currentTime)}
        onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)}
        onEnded={() => setPlaying(false)} onError={() => setFailed(true)} />
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" size="sm" disabled={error || (requested && !url)} onClick={() => {
          if (!requested) setRequested(true);
          else if (player.current) {
            if (player.current.paused) play(player.current);
            else player.current.pause();
          }
        }}>{playing ? 'Tạm dừng' : 'Phát audio'}</Button>
        <Button type="button" size="sm" variant="outline" disabled={error || !duration}
          onClick={() => {
            seek(0);
            if (player.current) play(player.current);
          }}>Nghe lại</Button>
      </div>
      <div className="flex items-center gap-2">
        <input type="range" aria-label="Vị trí phát audio" min={0} max={duration || 1}
          step={0.1} value={Math.min(position, duration)} disabled={error || !duration}
          aria-valuetext={formatTime(position)} className="min-w-0 flex-1 accent-primary"
          onChange={(event) => seek(event.currentTarget.valueAsNumber)} />
        <span className="shrink-0 text-xs tabular-nums">
          {formatTime(position)} / {duration ? formatTime(duration) : '–:––'}
        </span>
      </div>
      {requested && !url && !error && <p role="status" className="text-xs">Đang tải âm thanh…</p>}
      {error && (
        <div className="flex flex-wrap items-center gap-2">
          <p role="alert" className="text-xs">Không phát được âm thanh.</p>
          <Button type="button" size="sm" variant="outline" onClick={() => {
            evictProtectedMediaEntry(userKey, path);
            setFailed(false);
            setPlaying(false);
            setDuration(0);
            setPosition(0);
            media.retry();
          }}>Tải lại audio</Button>
        </div>
      )}
    </div>
  );
}
