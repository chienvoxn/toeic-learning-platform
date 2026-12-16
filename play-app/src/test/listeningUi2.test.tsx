import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react-native';
import {
  AnswerOption,
  LessonCard,
  PlaybackControls,
  SpeedToggle,
  SubtitleToggle,
  nextPlaybackSpeed,
  nextSubtitleMode,
} from '@/components/molecules';
import {
  SyncedTranscript,
  VideoPlayerPanel,
  clampSeekMs,
  findActiveSegmentIndex,
} from '@/components/organisms';
import { colors } from '@/theme';

const SAMPLE_SEGMENTS = [
  { startMs: 0, endMs: 4000, text: 'Welcome to the listening lesson.' },
  { startMs: 4000, endMs: 9000, text: 'Please listen carefully to the dialogue.' },
  { startMs: 9000, endMs: 14000, text: 'Answer the questions below.' },
];

describe('VG-UI2 Listening Neo-Brutalism & Video Controls', () => {
  it('clamps seek targets between 0 and duration', () => {
    expect(clampSeekMs(-5000, 12000)).toBe(0);
    expect(clampSeekMs(3000, 12000)).toBe(3000);
    expect(clampSeekMs(15000, 12000)).toBe(12000);
    expect(clampSeekMs(-2000)).toBe(0);
  });

  it('cycles playback speed 0.75 -> 1 -> 1.25 -> 0.75', () => {
    expect(nextPlaybackSpeed(0.75)).toBe(1);
    expect(nextPlaybackSpeed(1)).toBe(1.25);
    expect(nextPlaybackSpeed(1.25)).toBe(0.75);

    const onChangeSpeed = jest.fn();
    render(<SpeedToggle speed={0.75} onChangeSpeed={onChangeSpeed} />);
    fireEvent.press(screen.getByRole('button', { name: /0\.75x/i }));
    expect(onChangeSpeed).toHaveBeenCalledWith(1);
  });

  it('toggles subtitle mode EN <-> OFF when VI is unavailable, and EN -> EN+VI -> OFF when VI is available', () => {
    expect(nextSubtitleMode('EN', false)).toBe('OFF');
    expect(nextSubtitleMode('OFF', false)).toBe('EN');
    expect(nextSubtitleMode('EN', true)).toBe('EN+VI');
    expect(nextSubtitleMode('EN+VI', true)).toBe('OFF');
    expect(nextSubtitleMode('OFF', true)).toBe('EN');

    const onChangeMode = jest.fn();
    render(<SubtitleToggle mode="EN" hasVi={false} onChangeMode={onChangeMode} />);
    fireEvent.press(screen.getByRole('button', { name: /Phụ đề: EN/i }));
    expect(onChangeMode).toHaveBeenCalledWith('OFF');
  });

  it('calls seekBy(-5000) and seekBy(5000) on PlaybackControls', () => {
    const onSeekBy = jest.fn();
    const onTogglePlay = jest.fn();
    render(
      <PlaybackControls
        isPlaying={false}
        onTogglePlay={onTogglePlay}
        onSeekBy={onSeekBy}
        supportsSeekAndSpeed
      />
    );

    fireEvent.press(screen.getByRole('button', { name: 'Tua lùi 5 giây' }));
    expect(onSeekBy).toHaveBeenCalledWith(-5000);

    fireEvent.press(screen.getByRole('button', { name: 'Tua tới 5 giây' }));
    expect(onSeekBy).toHaveBeenCalledWith(5000);

    fireEvent.press(screen.getByRole('button', { name: 'Phát' }));
    expect(onTogglePlay).toHaveBeenCalledTimes(1);
  });

  it('hides unsupported seek and speed controls for YouTube lessons', () => {
    render(
      <VideoPlayerPanel
        sourceType="YOUTUBE"
        title="YouTube Listening"
        youtubeVideoId="dQw4w9WgXcQ"
        transcriptSegments={SAMPLE_SEGMENTS}
      />
    );

    expect(screen.queryByRole('button', { name: 'Tua lùi 5 giây' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Tua tới 5 giây' })).toBeNull();
    expect(screen.queryByRole('button', { name: /Tốc độ phát/i })).toBeNull();
    // Subtitle toggle is still available when transcript exists
    expect(screen.getByRole('button', { name: /Phụ đề: EN/i })).toBeTruthy();
  });

  it('renders video frame with #111317 background and no hard shadow', () => {
    render(
      <VideoPlayerPanel
        sourceType="UPLOAD"
        title="MP4 Listening"
        streamUrl="https://cdn.example.com/video.mp4"
        transcriptSegments={SAMPLE_SEGMENTS}
      />
    );

    const frame = screen.getByTestId('video-frame');
    const flatStyle = Array.isArray(frame.props.style)
      ? Object.assign({}, ...frame.props.style)
      : frame.props.style;
    expect(flatStyle.backgroundColor).toBe(colors.media);
    expect(flatStyle.shadowOpacity).toBeUndefined();
    expect(flatStyle.elevation).toBeUndefined();
  });

  it('highlights active transcript line based on currentTimeMs and seeks on tap', () => {
    expect(findActiveSegmentIndex(SAMPLE_SEGMENTS, 1000)).toBe(0);
    expect(findActiveSegmentIndex(SAMPLE_SEGMENTS, 5500)).toBe(1);
    expect(findActiveSegmentIndex(SAMPLE_SEGMENTS, 10000)).toBe(2);

    const onSelectTime = jest.fn();
    const { rerender } = render(
      <SyncedTranscript
        segments={SAMPLE_SEGMENTS}
        currentTimeMs={1000}
        onSelectTime={onSelectTime}
      />
    );

    const line1 = screen.getByRole('button', {
      name: /Mốc 0:00: Welcome to the listening lesson\./i,
    });
    const line2 = screen.getByRole('button', {
      name: /Mốc 0:04: Please listen carefully to the dialogue\./i,
    });

    expect(line1.props.accessibilityState.selected).toBe(true);
    expect(line2.props.accessibilityState.selected).toBe(false);

    rerender(
      <SyncedTranscript
        segments={SAMPLE_SEGMENTS}
        currentTimeMs={5500}
        onSelectTime={onSelectTime}
      />
    );

    expect(
      screen.getByRole('button', {
        name: /Mốc 0:00: Welcome to the listening lesson\./i,
      }).props.accessibilityState.selected
    ).toBe(false);
    expect(
      screen.getByRole('button', {
        name: /Mốc 0:04: Please listen carefully to the dialogue\./i,
      }).props.accessibilityState.selected
    ).toBe(true);

    fireEvent.press(
      screen.getByRole('button', {
        name: /Mốc 0:09: Answer the questions below\./i,
      })
    );
    expect(onSelectTime).toHaveBeenCalledWith(9000);
  });

  it('renders LessonCard and AnswerOption with DS accessibility and status text', () => {
    const onPress = jest.fn();
    render(
      <LessonCard
        id="lesson-1"
        title="Airport Announcement"
        sourceType="UPLOAD"
        level="B1"
        hasTranscript
        onPress={onPress}
      />
    );
    fireEvent.press(screen.getByRole('button', { name: /Airport Announcement/i }));
    expect(onPress).toHaveBeenCalledWith('lesson-1');

    render(<AnswerOption choice="A" text="At Gate 5" state="correct" disabled />);
    expect(screen.getByText('Đúng')).toBeTruthy();

    render(<AnswerOption choice="B" text="At Gate 9" state="incorrect" disabled />);
    expect(screen.getByText('Sai')).toBeTruthy();
  });

  it('syncs controlled currentTimeMs via onTimeUpdate so transcript and +5s seek use live playback time', () => {
    const { Platform } = require('react-native');
    const prevOs = Platform.OS;
    Platform.OS = 'web';
    try {
      const onSelectTranscriptTime = jest.fn();
      function ControlledHarness() {
        const [timeMs, setTimeMs] = React.useState(0);
        return (
          <VideoPlayerPanel
            sourceType="UPLOAD"
            title="Controlled MP4"
            streamUrl="https://cdn.example.com/video.mp4"
            transcriptSegments={SAMPLE_SEGMENTS}
            currentTimeMs={timeMs}
            onTimeUpdate={setTimeMs}
            onSelectTranscriptTime={onSelectTranscriptTime}
          />
        );
      }

      const { UNSAFE_getByType } = render(<ControlledHarness />);
      const videoEl = UNSAFE_getByType('video' as never);

      // Simulate playback advancing to 5.5s
      fireEvent(videoEl, 'timeUpdate', { currentTarget: { currentTime: 5.5 } });

      expect(
        screen.getByRole('button', {
          name: /Mốc 0:04: Please listen carefully to the dialogue\./i,
        }).props.accessibilityState.selected
      ).toBe(true);

      // Pressing +5s should seek to 5500 + 5000 = 10500ms (not 0 + 5000)
      fireEvent.press(screen.getByRole('button', { name: 'Tua tới 5 giây' }));
      expect(onSelectTranscriptTime).toHaveBeenCalledWith(10500);

      // Advance playback to 60s (60000ms) -> +5s must seek to 65000ms (65s)
      fireEvent(videoEl, 'timeUpdate', { currentTarget: { currentTime: 60 } });
      fireEvent.press(screen.getByRole('button', { name: 'Tua tới 5 giây' }));
      expect(onSelectTranscriptTime).toHaveBeenLastCalledWith(65000);

      // At 0s, -5s clamps to 0ms
      fireEvent(videoEl, 'timeUpdate', { currentTarget: { currentTime: 0 } });
      fireEvent.press(screen.getByRole('button', { name: 'Tua lùi 5 giây' }));
      expect(onSelectTranscriptTime).toHaveBeenLastCalledWith(0);
    } finally {
      Platform.OS = prevOs;
    }
  });

  it('does not pause native player when 250ms poll sees playing=false during buffering', () => {
    const { pollNativePlayerTime } = require('@/components/organisms/NativeVideoPlayers.native');
    const mockPlayer = {
      play: jest.fn(),
      pause: jest.fn(),
      playing: false,
      currentTime: 2.5,
      duration: 10,
    };
    const onTimeUpdate = jest.fn();

    pollNativePlayerTime(mockPlayer, onTimeUpdate);

    expect(onTimeUpdate).toHaveBeenCalledWith(2500, 10000);
    expect(mockPlayer.pause).not.toHaveBeenCalled();
  });

  it('computes 16:9 YouTube player height from container width and clamps to maxHeight on 667x375 and 768x1024', () => {
    const {
      computeYoutubePlayerHeight,
    } = require('@/components/organisms/NativeVideoPlayers.native');
    // Uncapped 16:9
    expect(computeYoutubePlayerHeight(350)).toBe(197);
    expect(computeYoutubePlayerHeight(390)).toBe(219);
    expect(computeYoutubePlayerHeight(0)).toBe(0);
    // Landscape phone 667x375 (maxHeight = 135)
    expect(computeYoutubePlayerHeight(635, 135)).toBe(135);
    // Tablet 768x1024 (maxHeight = 369)
    expect(computeYoutubePlayerHeight(736, 369)).toBe(369);
    expect(computeYoutubePlayerHeight(608, 369)).toBe(342);
  });

  it('renders sticky player outside ScrollView with maxWidth 640 and no clipping while header, transcript, and exercises scroll', () => {
    const { VideoLessonTemplate } = require('@/components/templates');
    const RN = require('react-native');
    const { UNSAFE_getByType } = render(
      <VideoLessonTemplate
        header={<RN.Text testID="study-header">Header</RN.Text>}
        player={<RN.Text testID="sticky-player">StickyPlayer</RN.Text>}
        transcriptSection={<RN.Text testID="transcript-body">Transcript</RN.Text>}
        exerciseSection={<RN.Text testID="exercise-body">Exercises</RN.Text>}
      />
    );

    const stickyBox = screen.getByTestId('sticky-video-container');
    const flatStickyStyle = Array.isArray(stickyBox.props.style)
      ? Object.assign({}, ...stickyBox.props.style)
      : stickyBox.props.style;
    expect(flatStickyStyle.maxWidth).toBe(640);
    expect(flatStickyStyle.overflow).toBeUndefined();

    const scrollView = UNSAFE_getByType(RN.ScrollView);
    const serializedScroll = JSON.stringify(scrollView.props.children);
    expect(serializedScroll).toContain('study-header');
    expect(serializedScroll).toContain('transcript-body');
    expect(serializedScroll).toContain('exercise-body');
    expect(serializedScroll).not.toContain('sticky-player');
    expect(screen.getByTestId('sticky-player')).toBeTruthy();
  });

  it('caps videoFrame maxHeight on wide desktop (1280x720) and landscape phone (667x375) so PlaybackControls stay visible', () => {
    for (const vpHeight of [720, 375]) {
      const { unmount } = render(
        <VideoPlayerPanel
          sourceType="UPLOAD"
          title="Wide Viewport Video"
          streamUrl="https://cdn.example.com/video.mp4"
          transcriptSegments={SAMPLE_SEGMENTS}
          viewportHeight={vpHeight}
          renderTranscript={false}
        />
      );

      const frame = screen.getByTestId('video-frame');
      const flatStyle = Array.isArray(frame.props.style)
        ? Object.assign({}, ...frame.props.style)
        : frame.props.style;
      expect(flatStyle.maxHeight).toBe(Math.round(vpHeight * 0.36));
      expect(vpHeight - flatStyle.maxHeight).toBeGreaterThan(0);
      expect(screen.getByRole('button', { name: 'Tua lùi 5 giây' })).toBeTruthy();
      expect(screen.getByRole('button', { name: 'Tua tới 5 giây' })).toBeTruthy();
      unmount();
    }
  });

  it('renders YouTube transcript lines as non-interactive text without seek', () => {
    render(
      <VideoPlayerPanel
        sourceType="YOUTUBE"
        title="YouTube Transcript"
        youtubeVideoId="dQw4w9WgXcQ"
        transcriptSegments={SAMPLE_SEGMENTS}
      />
    );

    const line = screen.getByRole('text', {
      name: /Mốc 0:00: Welcome to the listening lesson\./i,
    });
    expect(line).toBeTruthy();
    expect(
      screen.queryByRole('button', {
        name: /Mốc 0:00: Welcome to the listening lesson\./i,
      })
    ).toBeNull();
  });
});
