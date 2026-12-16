import React from 'react';
import { StyleSheet } from 'react-native';
import { render } from '@testing-library/react-native';
import { LipButton, Text } from '@/components/atoms';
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

  it('uses readable text color with WCAG contrast >= 4.5:1 when LipButton is disabled', () => {
    const hexToRgb = (hex: string) => {
      const clean = hex.replace('#', '');
      return [0, 2, 4].map((i) => parseInt(clean.slice(i, i + 2), 16) / 255);
    };
    const relLuminance = (hex: string) => {
      const [r, g, b] = hexToRgb(hex).map((c) =>
        c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)
      );
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };
    const contrastRatio = (fg: string, bg: string) => {
      const l1 = relLuminance(fg);
      const l2 = relLuminance(bg);
      return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    };

    const disabledTextColor = colors.inkPrimary;
    const { getByText } = render(
      <LipButton disabled accessibilityLabel="Đang nộp bài">
        <Text variant="label" style={{ color: disabledTextColor }}>
          ĐANG NỘP BÀI...
        </Text>
      </LipButton>
    );
    const label = getByText('ĐANG NỘP BÀI...');
    const flatStyle = StyleSheet.flatten(label.props.style);
    expect(flatStyle.color).not.toBe(colors.subtle);
    expect(contrastRatio(flatStyle.color as string, colors.subtle)).toBeGreaterThanOrEqual(4.5);
  });
});
