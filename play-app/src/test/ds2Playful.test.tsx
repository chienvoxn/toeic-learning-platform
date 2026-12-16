import React from 'react';
import { Animated, StyleSheet } from 'react-native';
import { fireEvent, render } from '@testing-library/react-native';
import * as Speech from 'expo-speech';
import {
  AudioButton,
  GamificationPill,
  LipButton,
  ProgressBar,
} from '@/components/atoms';
import {
  FlashcardFace,
  RatingButtons,
  XpGainToast,
} from '@/components/molecules';
import { borderWidths, colors, fontFamilies, motion, radii } from '@/theme';

jest.mock('expo-speech', () => ({
  speak: jest.fn(),
  stop: jest.fn(),
}));

describe('DS2 Playful & Gamified Design System', () => {
  it('locks DS2 tokens to exact specification values', () => {
    expect(colors.canvas).toBe('#F8FAFC');
    expect(colors.surface).toBe('#FFFFFF');
    expect(colors.subtle).toBe('#F1F5F9');
    expect(colors.media).toBe('#0F172A');
    expect(colors.inkPrimary).toBe('#1E293B');
    expect(colors.inkSecondary).toBe('#64748B');
    expect(colors.borderNeutral).toBe('#E2E8F0');
    expect(colors.borderLipNeutral).toBe('#CBD5E1');
    expect(colors.brandPrimary).toBe('#22C55E');
    expect(colors.brandPrimaryLip).toBe('#16A34A');
    expect(colors.brandSecondary).toBe('#0EA5E9');
    expect(colors.brandSecondaryLip).toBe('#0284C7');
    expect(colors.accentReward).toBe('#F59E0B');
    expect(colors.accentRewardLip).toBe('#D97706');
    expect(colors.accentRewardTint).toBe('#FEF3C7');
    expect(colors.accentDanger).toBe('#EF4444');
    expect(colors.accentDangerLip).toBe('#DC2626');
    expect(colors.accentDangerTint).toBe('#FEE2E2');
    expect(colors.accentBonus).toBe('#8B5CF6');
    expect(colors.accentBonusLip).toBe('#7C3AED');
    expect(colors.accentBonusTint).toBe('#F3E8FF');

    expect(fontFamilies.display).toBe('Nunito_800ExtraBold');
    expect(fontFamilies.heading).toBe('Nunito_700Bold');
    expect(fontFamilies.mono).toBe('JetBrainsMono_500Medium');

    expect(radii.card).toBe(24);
    expect(radii.button).toBe(16);
    expect(radii.input).toBe(16);
    expect(radii.pill).toBe(9999);
    expect(borderWidths.base).toBe(2);
    expect(borderWidths.lip).toBe(4);
    expect(motion.pressMs).toBe(80);
    expect(motion.flipMs).toBe(260);
  });

  it('renders LipButton with press, disabled, and accessibility states', () => {
    const onPress = jest.fn();
    const { getByTestId, rerender } = render(
      <LipButton onPress={onPress} testID="lip-btn" accessibilityLabel="Tiếp tục">
        <></>
      </LipButton>,
    );

    const btn = getByTestId('lip-btn');
    const faceBefore = btn.findAllByType(Animated.View)[0];
    const flatBefore = Object.assign({}, ...(Array.isArray(faceBefore.props.style) ? faceBefore.props.style : [faceBefore.props.style]));
    const totalBefore = (flatBefore.marginTop ?? 0) + (flatBefore.borderBottomWidth ?? 0);

    fireEvent(btn, 'pressIn');
    const facePressed = btn.findAllByType(Animated.View)[0];
    const flatPressed = Object.assign({}, ...(Array.isArray(facePressed.props.style) ? facePressed.props.style : [facePressed.props.style]));
    const totalPressed = (flatPressed.marginTop ?? 0) + (flatPressed.borderBottomWidth ?? 0);
    expect(totalPressed).toBe(totalBefore);

    fireEvent(btn, 'pressOut');
    fireEvent.press(btn);
    expect(onPress).toHaveBeenCalledTimes(1);

    const onPressDisabled = jest.fn();
    rerender(
      <LipButton onPress={onPressDisabled} disabled testID="lip-btn">
        <></>
      </LipButton>,
    );
    fireEvent.press(getByTestId('lip-btn'));
    expect(onPressDisabled).not.toHaveBeenCalled();
  });

  it('renders ProgressBar with top sheen highlight and accessibility value', () => {
    const { getByRole, getByTestId } = render(
      <ProgressBar value={3} max={10} />,
    );
    const bar = getByRole('progressbar');
    expect(bar.props.accessibilityValue).toEqual({ min: 0, max: 10, now: 3 });
    expect(getByTestId('progress-sheen')).toBeTruthy();
  });

  it('renders GamificationPill with vector icon and label', () => {
    const { getByText } = render(
      <GamificationPill icon="flame" label="7 ngày" />,
    );
    expect(getByText('7 ngày')).toBeTruthy();
  });

  it('AudioButton calls Speech.speak with word and en-US', () => {
    (Speech.speak as unknown as { mockClear: () => void }).mockClear();
    (Speech.stop as unknown as { mockClear: () => void }).mockClear();

    const { getByTestId } = render(
      <AudioButton text="negotiate" testID="audio-btn" />,
    );
    const audioBtn = getByTestId('audio-btn');
    const audioFace = audioBtn.findAllByType(Animated.View)[0];
    const audioStyle = StyleSheet.flatten(audioFace.props.style);
    expect(audioStyle.width).toBe(audioStyle.height);
    expect(audioStyle.width).toBeGreaterThanOrEqual(48);

    fireEvent.press(audioBtn);
    expect(Speech.stop).toHaveBeenCalled();
    expect(Speech.speak).toHaveBeenCalledWith('negotiate', { language: 'en-US' });
  });

  it('FlashcardFace front shows word, IPA, audio, hint and NO meaning', () => {
    const { getByText, queryByText, getByTestId } = render(
      <FlashcardFace
        side="front"
        englishWord="negotiate"
        ipa="/nɪˈɡəʊʃieɪt/"
        vietnameseMeaning="đàm phán"
      />,
    );
    expect(getByText('negotiate')).toBeTruthy();
    expect(getByText('/nɪˈɡəʊʃieɪt/')).toBeTruthy();
    expect(getByTestId('flashcard-front-audio')).toBeTruthy();
    expect(getByText('Chạm để xem nghĩa')).toBeTruthy();
    expect(queryByText('đàm phán')).toBeNull();
  });

  it('FlashcardFace back shows word, audio, POS, meaning, and highlighted example', () => {
    const { getAllByText, getByText, getByTestId } = render(
      <FlashcardFace
        side="back"
        englishWord="negotiate"
        ipa="/nɪˈɡəʊʃieɪt/"
        partOfSpeech="verb"
        vietnameseMeaning="đàm phán"
        exampleSentenceEn="We will negotiate the contract."
        exampleSentenceVi="Chúng tôi sẽ đàm phán hợp đồng."
      />,
    );
    expect(getAllByText('negotiate').length).toBeGreaterThanOrEqual(2);
    expect(getByTestId('flashcard-back-audio')).toBeTruthy();
    expect(getByText('verb')).toBeTruthy();
    expect(getByText('đàm phán')).toBeTruthy();
    expect(getByText('Chúng tôi sẽ đàm phán hợp đồng.')).toBeTruthy();
  });

  it('RatingButtons renders 4 SRS options with server interval labels', () => {
    const onRate = jest.fn();
    const { getByText } = render(
      <RatingButtons
        options={[
          { rating: 'AGAIN', label: 'Quên', intervalLabel: '1m', shortcut: '1' },
          { rating: 'HARD', label: 'Khó', intervalLabel: '10m', shortcut: '2' },
          { rating: 'GOOD', label: 'Tốt', intervalLabel: '1d', shortcut: '3' },
          { rating: 'EASY', label: 'Dễ', intervalLabel: '4d', shortcut: '4' },
        ]}
        onRate={onRate}
      />,
    );
    expect(getByText('Quên')).toBeTruthy();
    expect(getByText('1m')).toBeTruthy();
    expect(getByText('Khó')).toBeTruthy();
    expect(getByText('10m')).toBeTruthy();
    expect(getByText('Tốt')).toBeTruthy();
    expect(getByText('1d')).toBeTruthy();
    expect(getByText('Dễ')).toBeTruthy();
    expect(getByText('4d')).toBeTruthy();
  });

  it('XpGainToast renders +N XP only when xpDelta > 0', () => {
    const { queryByTestId, rerender, getByText } = render(
      <XpGainToast xpDelta={0} reduceMotion />,
    );
    expect(queryByTestId('xp-gain-toast')).toBeNull();

    rerender(<XpGainToast xpDelta={15} reduceMotion />);
    expect(queryByTestId('xp-gain-toast')).toBeTruthy();
    expect(getByText('+15 XP')).toBeTruthy();
  });
});
