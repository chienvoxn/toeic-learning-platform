import React from 'react';
import { fireEvent, render } from '@testing-library/react-native';
import { Button, HardShadow, PressableBrutal, Text, TextInput } from '@/components/atoms';
import { FlashcardFace, RatingButtons, XpGainToast } from '@/components/molecules';
import { FlashcardDeck } from '@/components/organisms';
import { BADGE_NAMES, getBadgeDisplayName } from '@/lib/badgeNames';
import { borderWidths, colors, fontFamilies, radii, shadows, spacing } from '@/theme';

describe('VG-UI1 Neo-Brutalism Design System', () => {
  it('locks design tokens to the DS-neo-brutalism-design-system specification', () => {
    expect(colors.canvas).toBe('#FAF9F5');
    expect(colors.surface).toBe('#FFFFFF');
    expect(colors.subtle).toBe('#F2EFE9');
    expect(colors.media).toBe('#111317');
    expect(colors.inkPrimary).toBe('#18181B');
    expect(colors.inkSecondary).toBe('#52525B');
    expect(colors.accentPrimary).toBe('#1D4ED8');
    expect(colors.accentHighlight).toBe('#FDE047');

    expect(colors.srsAgain).toBe('#DC2626');
    expect(colors.srsAgainTint).toBe('#FEF2F2');
    expect(colors.srsHard).toBe('#D97706');
    expect(colors.srsHardTint).toBe('#FFFBEB');
    expect(colors.srsGood).toBe('#16A34A');
    expect(colors.srsGoodTint).toBe('#F0FDF4');
    expect(colors.srsEasy).toBe('#0284C7');
    expect(colors.srsEasyTint).toBe('#F0F9FF');

    expect(fontFamilies.display).toBe('SpaceGrotesk_700Bold');
    expect(fontFamilies.bodyRegular).toBe('PlusJakartaSans_400Regular');
    expect(fontFamilies.bodyMedium).toBe('PlusJakartaSans_500Medium');
    expect(fontFamilies.bodySemiBold).toBe('PlusJakartaSans_600SemiBold');
    expect(fontFamilies.mono).toBe('JetBrainsMono_400Regular');

    expect(spacing.screenPaddingHorizontal).toBe(20);
    expect(radii.card).toBe(12);
    expect(radii.button).toBe(10);
    expect(radii.input).toBe(10);
    expect(radii.pill).toBe(9999);
    expect(borderWidths.thin).toBe(1.5);
    expect(borderWidths.base).toBe(2);

    expect(shadows.brutal.shadowOffset).toEqual({ width: 3, height: 3 });
    expect(shadows.brutalSm.shadowOffset).toEqual({ width: 2, height: 2 });
    expect(shadows.brutalLg.shadowOffset).toEqual({ width: 4, height: 4 });
    expect(shadows.brutal.shadowRadius).toBe(0);
  });

  it('renders HardShadow and PressableBrutal with press interaction', () => {
    const onPress = jest.fn();
    const { getByTestId, getByText } = render(
      <HardShadow offset={3}>
        <PressableBrutal onPress={onPress} testID="brutal-btn">
          <Text>Nhấn</Text>
        </PressableBrutal>
      </HardShadow>,
    );

    expect(getByText('Nhấn')).toBeTruthy();
    const btn = getByTestId('brutal-btn');
    fireEvent(btn, 'pressIn');
    fireEvent(btn, 'pressOut');
    fireEvent.press(btn);
    expect(onPress).toHaveBeenCalledTimes(1);
  });

  it('maps all 11 badge codes to Vietnamese names and safely falls back for unknown codes', () => {
    expect(Object.keys(BADGE_NAMES)).toHaveLength(11);
    expect(getBadgeDisplayName('FIRST_REVIEW')).toBe('Lần ôn đầu tiên');
    expect(getBadgeDisplayName('STREAK_7')).toBe('Chuỗi 7 ngày');
    expect(getBadgeDisplayName('UNKNOWN_BADGE_XYZ')).toBe('UNKNOWN_BADGE_XYZ');
  });

  it('renders FlashcardFace front with word + IPA only (no meaning or partOfSpeech)', () => {
    const { getByText, queryByText } = render(
      <FlashcardFace
        side="front"
        englishWord="negotiate"
        ipa="/nɪˈɡoʊʃieɪt/"
        partOfSpeech="verb"
        vietnameseMeaning="đàm phán"
        exampleSentenceEn="We need to negotiate the contract."
      />,
    );

    expect(getByText('negotiate')).toBeTruthy();
    expect(getByText('/nɪˈɡoʊʃieɪt/')).toBeTruthy();
    expect(queryByText('đàm phán')).toBeNull();
    expect(queryByText('verb')).toBeNull();
    expect(queryByText('We need to negotiate the contract.')).toBeNull();
  });

  it('renders FlashcardFace back with meaning, partOfSpeech, and example', () => {
    const { getByText } = render(
      <FlashcardFace
        side="back"
        englishWord="negotiate"
        ipa="/nɪˈɡoʊʃieɪt/"
        partOfSpeech="verb"
        vietnameseMeaning="đàm phán"
        exampleSentenceEn="We need to negotiate the contract."
      />,
    );

    expect(getByText('đàm phán')).toBeTruthy();
    expect(getByText('verb')).toBeTruthy();
    expect(getByText(/contract/)).toBeTruthy();
  });

  it('renders FlashcardDeck dock before and after flip', () => {
    const onFlip = jest.fn();
    const onRate = jest.fn();
    const options = [
      { rating: 'AGAIN' as const, label: 'Học lại', intervalLabel: '1 phút', shortcut: '1' },
      { rating: 'HARD' as const, label: 'Khó', intervalLabel: '6 phút', shortcut: '2' },
      { rating: 'GOOD' as const, label: 'Tốt', intervalLabel: '10 phút', shortcut: '3' },
      { rating: 'EASY' as const, label: 'Dễ', intervalLabel: '4 ngày', shortcut: '4' },
    ];

    const { getByText, queryByText, rerender } = render(
      <FlashcardDeck
        englishWord="negotiate"
        ipa="/nɪˈɡoʊʃieɪt/"
        vietnameseMeaning="đàm phán"
        isFlipped={false}
        onFlip={onFlip}
        ratingOptions={options}
        onRate={onRate}
        reduceMotion
      />,
    );

    expect(getByText('Hiện đáp án')).toBeTruthy();
    expect(queryByText('Học lại')).toBeNull();

    rerender(
      <FlashcardDeck
        englishWord="negotiate"
        ipa="/nɪˈɡoʊʃieɪt/"
        vietnameseMeaning="đàm phán"
        isFlipped
        onFlip={onFlip}
        ratingOptions={options}
        onRate={onRate}
        reduceMotion
      />,
    );

    expect(queryByText('Hiện đáp án')).toBeNull();
    expect(getByText('Học lại')).toBeTruthy();
    expect(getByText('1 phút')).toBeTruthy();
    expect(getByText('4 ngày')).toBeTruthy();
  });

  it('renders RatingButtons with server interval labels', () => {
    const onRate = jest.fn();
    const { getByText } = render(
      <RatingButtons
        options={[
          { rating: 'AGAIN', label: 'Học lại', intervalLabel: '1m', shortcut: '1' },
          { rating: 'HARD', label: 'Khó', intervalLabel: '10m', shortcut: '2' },
          { rating: 'GOOD', label: 'Tốt', intervalLabel: '1d', shortcut: '3' },
          { rating: 'EASY', label: 'Dễ', intervalLabel: '4d', shortcut: '4' },
        ]}
        onRate={onRate}
      />,
    );

    expect(getByText('1m')).toBeTruthy();
    expect(getByText('10m')).toBeTruthy();
    expect(getByText('1d')).toBeTruthy();
    expect(getByText('4d')).toBeTruthy();
    fireEvent.press(getByText('Tốt'));
    expect(onRate).toHaveBeenCalledWith('GOOD');
  });

  it('renders static XpGainToast only when xpDelta > 0 and never shows celebration', () => {
    const { queryByText, rerender } = render(
      <XpGainToast xpDelta={0} leveledUpTo={3} />,
    );
    expect(queryByText(/\+0 XP/)).toBeNull();
    expect(queryByText(/Lên cấp/)).toBeNull();

    rerender(<XpGainToast xpDelta={8} leveledUpTo={3} />);
    expect(queryByText('+8 XP')).toBeTruthy();
    expect(queryByText(/Lên cấp/)).toBeNull();
  });

  it('keeps TextInput mounted across focus, blur, and error changes while updating focus border', () => {
    const { getByTestId, rerender } = render(
      <TextInput label="Email" testID="stable-input" />,
    );

    const initialNode = getByTestId('stable-input');
    fireEvent(initialNode, 'focus');
    const focusedNode = getByTestId('stable-input');
    expect(focusedNode).toBe(initialNode);
    expect(focusedNode.props.style).toEqual(
      expect.arrayContaining([expect.objectContaining({ borderColor: colors.accentPrimary })]),
    );

    fireEvent(focusedNode, 'blur');
    expect(getByTestId('stable-input')).toBe(initialNode);

    rerender(<TextInput label="Email" testID="stable-input" error="Lỗi" />);
    expect(getByTestId('stable-input')).toBe(initialNode);
  });

  it('reports accessibilityState.busy on Button when loading is true', () => {
    const { getByTestId } = render(
      <Button label="Đăng nhập" onPress={() => {}} loading testID="loading-btn" />,
    );
    expect(getByTestId('loading-btn').props.accessibilityState).toEqual({
      disabled: true,
      busy: true,
    });
  });
});
