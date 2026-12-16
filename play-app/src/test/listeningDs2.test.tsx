import React from 'react';
import { StyleSheet } from 'react-native';
import { render } from '@testing-library/react-native';
import {
  AnswerOption,
  LessonCard,
  PlaybackControls,
  SpeedToggle,
  SubtitleToggle,
  TranscriptLine,
} from '@/components/molecules';
import { colors } from '@/theme';

describe('VG-UI4 DS2 Listening Re-skin', () => {
  it('renders LessonCard with LipSurface, source pill, and difficulty pill', () => {
    const { getByTestId, getByText } = render(
      <LessonCard
        id="l1"
        title="Airport Check-in"
        sourceType="YOUTUBE"
        level="B1"
        hasTranscript
        hasExercises
        onPress={jest.fn()}
      />
    );
    const card = getByTestId('lesson-card-l1');
    const flatStyle = StyleSheet.flatten(card.props.style);
    expect(flatStyle.borderRadius).toBe(24);
    expect(flatStyle.borderColor).toBe(colors.borderNeutral);
    expect(flatStyle.borderBottomColor).toBe(colors.borderLipNeutral);
    expect(getByText('YouTube')).toBeTruthy();
    expect(getByText('B1')).toBeTruthy();
  });

  it('highlights active TranscriptLine with #FEF3C7 background and #F59E0B left bar', () => {
    const { getByRole } = render(
      <TranscriptLine
        startMs={1200}
        text="Welcome aboard."
        active
        onPress={jest.fn()}
      />
    );
    const row = getByRole('button');
    const flatStyle = StyleSheet.flatten(row.props.style);
    expect(flatStyle.backgroundColor).toBe('#FEF3C7');
    expect(flatStyle.borderLeftWidth).toBe(4);
    expect(flatStyle.borderLeftColor).toBe('#F59E0B');
  });

  it('renders AnswerOption correct and incorrect states with both icon and text', () => {
    const { getByText, rerender } = render(
      <AnswerOption choice="A" text="Option A" state="correct" disabled />
    );
    expect(getByText('Đúng')).toBeTruthy();
    expect(getByText('checkmark-circle')).toBeTruthy();

    rerender(<AnswerOption choice="B" text="Option B" state="incorrect" disabled />);
    expect(getByText('Sai')).toBeTruthy();
    expect(getByText('close-circle')).toBeTruthy();
  });

  it('ensures touch targets >= 48px for playback chips', () => {
    const { getByLabelText } = render(
      <>
        <SpeedToggle speed={1} onChangeSpeed={jest.fn()} />
        <SubtitleToggle mode="EN" hasVi onChangeMode={jest.fn()} />
        <PlaybackControls
          isPlaying={false}
          onTogglePlay={jest.fn()}
          onSeekBy={jest.fn()}
        />
      </>
    );

    const speedChip = getByLabelText('Tốc độ phát 1x, chạm để đổi');
    const subChip = getByLabelText('Phụ đề: EN, chạm để đổi');
    const seekBack = getByLabelText('Tua lùi 5 giây');

    for (const el of [speedChip, subChip, seekBack]) {
      const style = StyleSheet.flatten(
        typeof el.props.style === 'function' ? el.props.style({ pressed: false }) : el.props.style
      );
      expect(style.minHeight).toBeGreaterThanOrEqual(48);
    }
  });
});
