import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Platform, StyleSheet, View, useWindowDimensions } from 'react-native';
import { Button, Spinner, Text } from '@/components/atoms';
import {
  PlaybackControls,
  PlaybackSpeed,
  SubtitleMode,
  SubtitleToggle,
} from '@/components/molecules';
import { colors, radii, spacing } from '@/theme';
import { NativeMp4Player, NativeYoutubePlayer } from './NativeVideoPlayers';
import { SyncedTranscript, TranscriptSegmentView } from './SyncedTranscript';

export type { TranscriptSegmentView };

export function clampSeekMs(targetMs: number, durationMs?: number): number {
  const nonNegative = Math.max(0, targetMs);
  if (typeof durationMs === 'number' && durationMs > 0) {
    return Math.min(durationMs, nonNegative);
  }
  return nonNegative;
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
  onTimeUpdate?: (ms: number) => void;
  onSelectTranscriptTime?: (startMs: number) => void;
  reduceMotion?: boolean;
  renderTranscript?: boolean;
  subtitleMode?: SubtitleMode;
  onSubtitleModeChange?: (mode: SubtitleMode) => void;
  externalSeek?: { ms: number; seq: number } | null;
  externalPauseSeq?: number;
  viewportHeight?: number;
}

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
  currentTimeMs: controlledTimeMs,
  onTimeUpdate,
  onSelectTranscriptTime,
  reduceMotion = false,
  renderTranscript = true,
  subtitleMode: controlledSubtitleMode,
  onSubtitleModeChange,
  externalSeek,
  externalPauseSeq = 0,
  viewportHeight,
}: VideoPlayerPanelProps) {
  const { height: windowHeight } = useWindowDimensions();
  const videoFrameMaxHeight = Math.round((viewportHeight ?? windowHeight) * 0.36);
  const [internalTimeMs, setInternalTimeMs] = useState(0);
  const [durationMs, setDurationMs] = useState<number | undefined>(undefined);
  const [isPlaying, setIsPlaying] = useState(Platform.OS !== 'web');
  const [speed, setSpeed] = useState<PlaybackSpeed>(1);
  const [internalSubtitleMode, setInternalSubtitleMode] = useState<SubtitleMode>('EN');
  const [seekRequest, setSeekRequest] = useState<{ ms: number; seq: number } | null>(null);
  const webVideoRef = useRef<HTMLVideoElement | null>(null);
  const lastExternalSeekSeqRef = useRef<number | null>(externalSeek?.seq ?? null);
  const lastExternalPauseSeqRef = useRef<number>(externalPauseSeq);

  useEffect(() => {
    if (externalPauseSeq > 0 && externalPauseSeq !== lastExternalPauseSeqRef.current) {
      lastExternalPauseSeqRef.current = externalPauseSeq;
      if (Platform.OS === 'web' && webVideoRef.current) {
        webVideoRef.current.pause?.();
      }
      setIsPlaying(false);
    }
  }, [externalPauseSeq]);

  const subtitleMode = controlledSubtitleMode ?? internalSubtitleMode;
  const setSubtitleMode = useCallback(
    (next: SubtitleMode) => {
      setInternalSubtitleMode(next);
      onSubtitleModeChange?.(next);
    },
    [onSubtitleModeChange]
  );

  const activeTimeMs = controlledTimeMs ?? internalTimeMs;
  const hasTranscript = transcriptSegments.length > 0;
  // TranscriptSegment API currently provides EN text only (no VI translation field).
  const hasViTranscript = false;

  const updateTime = useCallback(
    (ms: number) => {
      setInternalTimeMs(ms);
      onTimeUpdate?.(ms);
    },
    [onTimeUpdate]
  );

  useEffect(() => {
    if (!externalSeek || externalSeek.seq === lastExternalSeekSeqRef.current) return;
    lastExternalSeekSeqRef.current = externalSeek.seq;
    const clamped = clampSeekMs(externalSeek.ms, durationMs);
    updateTime(clamped);
    if (Platform.OS === 'web' && webVideoRef.current) {
      webVideoRef.current.currentTime = clamped / 1000;
    } else {
      setSeekRequest({ ms: clamped, seq: externalSeek.seq });
    }
  }, [durationMs, externalSeek, updateTime]);

  const handleSeekTo = useCallback(
    (targetMs: number) => {
      const clamped = clampSeekMs(targetMs, durationMs);
      updateTime(clamped);
      if (Platform.OS === 'web' && webVideoRef.current) {
        webVideoRef.current.currentTime = clamped / 1000;
      } else {
        setSeekRequest((prev) => ({ ms: clamped, seq: (prev?.seq ?? 0) + 1 }));
      }
      onSelectTranscriptTime?.(clamped);
    },
    [durationMs, onSelectTranscriptTime, updateTime]
  );

  const handleSeekBy = useCallback(
    (deltaMs: number) => {
      const liveMs =
        Platform.OS === 'web' &&
        webVideoRef.current &&
        typeof webVideoRef.current.currentTime === 'number'
          ? Math.round(webVideoRef.current.currentTime * 1000)
          : internalTimeMs;
      handleSeekTo(liveMs + deltaMs);
    },
    [handleSeekTo, internalTimeMs]
  );

  const handleTogglePlay = useCallback(() => {
    if (Platform.OS === 'web' && webVideoRef.current) {
      if (webVideoRef.current.paused) {
        void webVideoRef.current.play?.();
        setIsPlaying(true);
      } else {
        webVideoRef.current.pause?.();
        setIsPlaying(false);
      }
      return;
    }
    setIsPlaying((prev) => !prev);
  }, []);

  const handleChangeSpeed = useCallback((next: PlaybackSpeed) => {
    setSpeed(next);
    if (Platform.OS === 'web' && webVideoRef.current) {
      webVideoRef.current.playbackRate = next;
    }
  }, []);

  const renderPlayer = () => {
    if (sourceType === 'YOUTUBE') {
      if (!youtubeVideoId) {
        return (
          <View style={styles.fallbackBox}>
            <Text variant="body" style={{ color: colors.destructiveForeground }}>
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
            height: '100%',
            border: 'none',
          },
        });
      }

      return <NativeYoutubePlayer videoId={youtubeVideoId} maxHeight={videoFrameMaxHeight} />;
    }

    if (playbackLoading) {
      return (
        <View style={styles.fallbackBox} accessibilityLabel="Đang tải video">
          <Spinner size="large" />
          <Text variant="caption" style={{ color: colors.surface }}>
            Đang khởi tạo phiên phát video...
          </Text>
        </View>
      );
    }

    if (playbackError) {
      return (
        <View style={styles.fallbackBox}>
          <Text variant="body" style={{ color: colors.destructiveForeground }}>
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
          <Text variant="caption" style={{ color: colors.surface }}>
            Chưa có luồng phát video.
          </Text>
        </View>
      );
    }

    if (Platform.OS === 'web') {
      return React.createElement('video', {
        ref: webVideoRef,
        src: streamUrl,
        controls: false,
        playsInline: true,
        controlsList: 'nodownload',
        onTimeUpdate: (e: { currentTarget: HTMLVideoElement }) => {
          updateTime(Math.round(e.currentTarget.currentTime * 1000));
        },
        onLoadedMetadata: (e: { currentTarget: HTMLVideoElement }) => {
          if (Number.isFinite(e.currentTarget.duration) && e.currentTarget.duration > 0) {
            setDurationMs(Math.round(e.currentTarget.duration * 1000));
          }
          e.currentTarget.playbackRate = speed;
        },
        onPlay: () => setIsPlaying(true),
        onPause: () => setIsPlaying(false),
        style: {
          width: '100%',
          height: '100%',
          backgroundColor: colors.media,
        },
      });
    }

    return (
      <NativeMp4Player
        streamUrl={streamUrl}
        cookieHeader={cookieHeader}
        isPlaying={isPlaying}
        playbackRate={speed}
        seekRequest={seekRequest}
        maxHeight={videoFrameMaxHeight}
        onTimeUpdate={(ms, dur) => {
          updateTime(ms);
          if (typeof dur === 'number') setDurationMs(dur);
        }}
      />
    );
  };

  return (
    <View style={styles.container}>
      <View
        style={[styles.videoFrame, { maxHeight: videoFrameMaxHeight }]}
        testID="video-frame"
      >
        {renderPlayer()}
      </View>

      {sourceType === 'YOUTUBE' ? (
        <Text variant="caption" style={{ color: colors.inkSecondary }}>
          Phát qua trình phát YouTube chính thức.
        </Text>
      ) : null}

      {sourceType === 'UPLOAD' ? (
        <PlaybackControls
          isPlaying={isPlaying}
          onTogglePlay={handleTogglePlay}
          onSeekBy={handleSeekBy}
          speed={speed}
          onChangeSpeed={handleChangeSpeed}
          supportsSeekAndSpeed
          hasTranscript={hasTranscript}
          hasViTranscript={hasViTranscript}
          subtitleMode={subtitleMode}
          onChangeSubtitleMode={setSubtitleMode}
          disabled={!streamUrl || playbackLoading}
        />
      ) : hasTranscript ? (
        <View style={styles.ytControlsRow}>
          <SubtitleToggle
            mode={subtitleMode}
            hasVi={hasViTranscript}
            onChangeMode={setSubtitleMode}
          />
        </View>
      ) : null}

      {renderTranscript ? (
        <SyncedTranscript
          segments={transcriptSegments}
          currentTimeMs={activeTimeMs}
          subtitleMode={subtitleMode}
          reduceMotion={reduceMotion}
          onSelectTime={sourceType === 'UPLOAD' ? handleSeekTo : undefined}
        />
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    gap: spacing.md,
  },
  videoFrame: {
    width: '100%',
    aspectRatio: 16 / 9,
    backgroundColor: colors.media,
    borderRadius: radii.lg,
    overflow: 'hidden',
  },
  fallbackBox: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.sm,
    padding: spacing.md,
    backgroundColor: colors.media,
  },
  ytControlsRow: {
    flexDirection: 'row',
    justifyContent: 'flex-end',
  },
});
