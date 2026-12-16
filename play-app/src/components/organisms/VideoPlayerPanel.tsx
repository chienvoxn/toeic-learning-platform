import React from 'react';
import { Platform, StyleSheet, View } from 'react-native';
import { Button, Spinner, Text } from '@/components/atoms';
import { TranscriptLine } from '@/components/molecules';
import { colors, radii, spacing } from '@/theme';

export interface TranscriptSegmentView {
  startMs: number;
  endMs: number;
  text: string;
}

export interface VideoPlayerPanelProps {
  sourceType: 'YOUTUBE' | 'UPLOAD';
  title: string;
  youtubeVideoId?: string | null;
  streamUrl?: string | null;
  cookieHeader?: string;
  playbackLoading?: boolean;
  playbackError?: string | null;
  onRetryPlayback?: () => void;
  transcriptSegments?: TranscriptSegmentView[];
  currentTimeMs?: number;
  onSelectTranscriptTime?: (startMs: number) => void;
}

import { NativeMp4Player, NativeYoutubePlayer } from './NativeVideoPlayers';

export function VideoPlayerPanel({
  sourceType,
  title,
  youtubeVideoId,
  streamUrl,
  cookieHeader,
  playbackLoading = false,
  playbackError = null,
  onRetryPlayback,
  transcriptSegments = [],
  currentTimeMs = 0,
  onSelectTranscriptTime,
}: VideoPlayerPanelProps) {
  const renderPlayer = () => {
    if (sourceType === 'YOUTUBE') {
      if (!youtubeVideoId) {
        return (
          <View style={styles.fallbackBox}>
            <Text variant="body" style={{ color: colors.destructive }}>
              Không tìm thấy mã video YouTube.
            </Text>
          </View>
        );
      }

      if (Platform.OS === 'web') {
        return React.createElement('iframe', {
          src: `https://www.youtube.com/embed/${encodeURIComponent(youtubeVideoId)}?enablejsapi=1&rel=0`,
          title,
          allow: 'accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture',
          allowFullScreen: true,
          style: {
            width: '100%',
            height: 220,
            border: 'none',
            borderRadius: radii.md,
          },
        });
      }

      return <NativeYoutubePlayer videoId={youtubeVideoId} />;
    }

    // UPLOAD (MP4)
    if (playbackLoading) {
      return (
        <View style={styles.fallbackBox} accessibilityLabel="Đang tải video">
          <Spinner size="large" />
          <Text variant="caption" style={{ color: colors.mutedForeground }}>
            Đang khởi tạo phiên phát video...
          </Text>
        </View>
      );
    }

    if (playbackError) {
      return (
        <View style={styles.fallbackBox}>
          <Text variant="body" style={{ color: colors.destructive }}>
            {playbackError}
          </Text>
          {onRetryPlayback ? (
            <Button label="Thử lại" onPress={onRetryPlayback} variant="outline" />
          ) : null}
        </View>
      );
    }

    if (!streamUrl) {
      return (
        <View style={styles.fallbackBox}>
          <Text variant="caption" style={{ color: colors.mutedForeground }}>
            Chưa có luồng phát video.
          </Text>
        </View>
      );
    }

    if (Platform.OS === 'web') {
      return React.createElement('video', {
        src: streamUrl,
        controls: true,
        controlsList: 'nodownload',
        style: {
          width: '100%',
          height: 220,
          borderRadius: radii.md,
          backgroundColor: colors.foreground,
        },
      });
    }

    return <NativeMp4Player streamUrl={streamUrl} cookieHeader={cookieHeader} />;
  };

  return (
    <View style={styles.container}>
      <View style={styles.playerBox}>{renderPlayer()}</View>
      {sourceType === 'YOUTUBE' ? (
        <Text variant="caption" style={{ color: colors.mutedForeground }}>
          Phát qua trình phát YouTube chính thức.
        </Text>
      ) : null}

      {transcriptSegments.length > 0 ? (
        <View style={styles.transcriptBox}>
          <Text variant="label">Transcript</Text>
          {transcriptSegments.map((seg, idx) => {
            const active =
              currentTimeMs >= seg.startMs && currentTimeMs <= seg.endMs;
            return (
              <TranscriptLine
                key={`${seg.startMs}-${idx}`}
                startMs={seg.startMs}
                text={seg.text}
                active={active}
                onPress={onSelectTranscriptTime}
              />
            );
          })}
        </View>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.sm,
  },
  playerBox: {
    borderRadius: radii.md,
    overflow: 'hidden',
    backgroundColor: colors.muted,
  },
  videoFrame: {
    width: '100%',
    height: 220,
  },
  fallbackBox: {
    height: 220,
    alignItems: 'center',
    justifyContent: 'center',
    padding: spacing.md,
    gap: spacing.sm,
  },
  transcriptBox: {
    backgroundColor: colors.card,
    borderRadius: radii.lg,
    borderWidth: 1,
    borderColor: colors.border,
    padding: spacing.md,
    gap: spacing.xs,
  },
});
