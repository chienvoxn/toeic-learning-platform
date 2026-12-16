import type { PlaybackSpeed } from '@/components/molecules';

export interface NativeYoutubePlayerProps {
  videoId: string;
  maxHeight?: number;
}

export function NativeYoutubePlayer(_props: NativeYoutubePlayerProps) {
  return null;
}

export interface NativeMp4PlayerProps {
  streamUrl: string;
  cookieHeader?: string;
  isPlaying?: boolean;
  playbackRate?: PlaybackSpeed;
  seekRequest?: { ms: number; seq: number } | null;
  onTimeUpdate?: (currentMs: number, durationMs?: number) => void;
  maxHeight?: number;
}

export function NativeMp4Player(_props: NativeMp4PlayerProps) {
  return null;
}
