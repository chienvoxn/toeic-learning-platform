import React, { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { VideoView, useVideoPlayer } from 'expo-video';
import YoutubePlayer from 'react-native-youtube-iframe';
import type { NativeMp4PlayerProps, NativeYoutubePlayerProps } from './NativeVideoPlayers';

export function computeYoutubePlayerHeight(width: number, maxHeight?: number): number {
  if (!Number.isFinite(width) || width <= 0) return 0;
  const raw = Math.round((width * 9) / 16);
  if (typeof maxHeight === 'number' && maxHeight > 0) {
    return Math.min(raw, maxHeight);
  }
  return raw;
}

export function NativeYoutubePlayer({ videoId, maxHeight }: NativeYoutubePlayerProps) {
  const [width, setWidth] = useState(0);
  const playerHeight = computeYoutubePlayerHeight(width, maxHeight);
  return (
    <View
      style={styles.youtubeWrap}
      onLayout={(e) => {
        const nextWidth = e.nativeEvent.layout.width;
        if (nextWidth > 0 && nextWidth !== width) {
          setWidth(nextWidth);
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
  maxHeight,
}: NativeMp4PlayerProps) {
  const [width, setWidth] = useState(0);
  const playerHeight = computeYoutubePlayerHeight(width, maxHeight);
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
    <View
      style={styles.youtubeWrap}
      onLayout={(e) => {
        const nextWidth = e.nativeEvent.layout.width;
        if (nextWidth > 0 && nextWidth !== width) {
          setWidth(nextWidth);
        }
      }}
    >
      <VideoView
        style={[
          styles.videoFrame,
          playerHeight > 0 ? { height: playerHeight } : maxHeight ? { maxHeight } : undefined,
        ]}
        player={player}
        allowsFullscreen
        allowsPictureInPicture
      />
    </View>
  );
}

const styles = StyleSheet.create({
  youtubeWrap: {
    width: '100%',
    alignItems: 'center',
    justifyContent: 'center',
  },
  videoFrame: {
    width: '100%',
  },
});
