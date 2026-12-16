import React from 'react';
import { StyleSheet } from 'react-native';
import { VideoView, useVideoPlayer } from 'expo-video';
import YoutubePlayer from 'react-native-youtube-iframe';

export function NativeYoutubePlayer({ videoId }: { videoId: string }) {
  return <YoutubePlayer height={220} videoId={videoId} />;
}

export function NativeMp4Player({
  streamUrl,
  cookieHeader,
}: {
  streamUrl: string;
  cookieHeader?: string;
}) {
  const source = cookieHeader
    ? { uri: streamUrl, headers: { Cookie: cookieHeader } }
    : { uri: streamUrl };
  const player = useVideoPlayer(source, (p) => {
    p.play();
  });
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
    height: 220,
  },
});
