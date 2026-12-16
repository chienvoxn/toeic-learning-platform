import React, { useEffect } from 'react';
import { StyleSheet } from 'react-native';
import { VideoView, useVideoPlayer } from 'expo-video';
import YoutubePlayer from 'react-native-youtube-iframe';
import type { NativeMp4PlayerProps, NativeYoutubePlayerProps } from './NativeVideoPlayers';

export function NativeYoutubePlayer({ videoId }: NativeYoutubePlayerProps) {
  return <YoutubePlayer height={220} videoId={videoId} />;
}

export function pollNativePlayerTime(
  player: { currentTime?: number; duration?: number },
  onTimeUpdate?: (currentMs: number, durationMs?: number) => void
) {
  const currentMs = Math.round((player.currentTime ?? 0) * 1000);
  const durationMs =
    typeof player.duration === 'number' && player.duration > 0
      ? Math.round(player.duration * 1000)
      : undefined;
  onTimeUpdate?.(currentMs, durationMs);
}

export function NativeMp4Player({
  streamUrl,
  cookieHeader,
  isPlaying = true,
  playbackRate = 1,
  seekRequest,
  onTimeUpdate,
}: NativeMp4PlayerProps) {
  const source = cookieHeader
    ? { uri: streamUrl, headers: { Cookie: cookieHeader } }
    : { uri: streamUrl };

  const player = useVideoPlayer(source, (p) => {
    p.play();
  });

  useEffect(() => {
    player.playbackRate = playbackRate;
  }, [player, playbackRate]);

  useEffect(() => {
    if (isPlaying) {
      player.play();
    } else {
      player.pause();
    }
  }, [player, isPlaying]);

  useEffect(() => {
    if (seekRequest) {
      player.currentTime = Math.max(0, seekRequest.ms / 1000);
    }
  }, [player, seekRequest]);

  useEffect(() => {
    const timer = setInterval(() => {
      pollNativePlayerTime(player, onTimeUpdate);
    }, 250);
    return () => clearInterval(timer);
  }, [player, onTimeUpdate]);

  return (
    <VideoView
      style={styles.videoFrame}
      player={player}
      allowsFullscreen
      allowsPictureInPicture
    />
  );
}

const styles = StyleSheet.create({
  videoFrame: {
    width: '100%',
    aspectRatio: 16 / 9,
  },
});
