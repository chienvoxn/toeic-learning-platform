import React, { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { VideoView, useVideoPlayer } from 'expo-video';
import YoutubePlayer from 'react-native-youtube-iframe';
import type { NativeMp4PlayerProps, NativeYoutubePlayerProps } from './NativeVideoPlayers';

export function computeYoutubePlayerHeight(width: number): number {
  if (!Number.isFinite(width) || width <= 0) return 0;
  return Math.round((width * 9) / 16);
}

export function NativeYoutubePlayer({ videoId }: NativeYoutubePlayerProps) {
  const [playerHeight, setPlayerHeight] = useState(0);
  return (
    <View
      style={styles.youtubeWrap}
      onLayout={(e) => {
        const next = computeYoutubePlayerHeight(e.nativeEvent.layout.width);
        if (next > 0 && next !== playerHeight) {
          setPlayerHeight(next);
        }
      }}
    >
      {playerHeight > 0 ? <YoutubePlayer height={playerHeight} videoId={videoId} /> : null}
    </View>
  );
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
  youtubeWrap: {
    width: '100%',
    aspectRatio: 16 / 9,
  },
  videoFrame: {
    width: '100%',
    aspectRatio: 16 / 9,
  },
});
