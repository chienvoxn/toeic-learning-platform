import React from 'react';
import { StyleProp, StyleSheet, ViewStyle } from 'react-native';
import { render } from '@testing-library/react-native';
import { IconButton } from '@/components/atoms';
import { StatTile } from '@/components/molecules';
import { BadgeShelf, StudyHeader } from '@/components/organisms';
import { borderWidths, colors, radii } from '@/theme';

function relativeLuminance(hex: string): number {
  const clean = hex.replace('#', '');
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  const toLinear = (c: number) =>
    c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  return 0.2126 * toLinear(r) + 0.7152 * toLinear(g) + 0.0722 * toLinear(b);
}

function contrastRatio(fg: string, bg: string): number {
  const l1 = relativeLuminance(fg);
  const l2 = relativeLuminance(bg);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

describe('VG-UI6 DS2 Cleanup & Contrast', () => {
  it('renders StudyHeader with LipSurface DS2 borders and no legacy shadowOffset/#18181B', () => {
    const tree = render(
      <StudyHeader
        displayName="Minh"
        level={3}
        totalXp={250}
        xpIntoLevel={50}
        xpForNextLevel={100}
        currentStreak={4}
        longestStreak={7}
      />,
    );

    const json = JSON.stringify(tree.toJSON());
    expect(json).not.toContain('shadowOffset');
    expect(json.toUpperCase()).not.toContain('#18181B');

    const rootNode = tree.toJSON() as { props?: { style?: unknown } };
    const flat = StyleSheet.flatten(rootNode.props?.style as StyleProp<ViewStyle>);
    expect(flat.borderColor).toBe(colors.borderNeutral);
    expect(flat.borderBottomColor).toBe(colors.borderLipNeutral);
    expect(flat.borderBottomWidth).toBe(borderWidths.lip);
    expect(flat.borderRadius).toBe(radii.card);
  });

  it('renders BadgeShelf with LipSurface DS2 borders and no legacy shadowOffset/#18181B', () => {
    const tree = render(
      <BadgeShelf badges={[{ code: 'FIRST_DECK', awardedAt: '2026-01-01T00:00:00Z' }]} />,
    );

    const json = JSON.stringify(tree.toJSON());
    expect(json).not.toContain('shadowOffset');
    expect(json.toUpperCase()).not.toContain('#18181B');

    const rootNode = tree.toJSON() as { props?: { style?: unknown } };
    const flat = StyleSheet.flatten(rootNode.props?.style as StyleProp<ViewStyle>);
    expect(flat.borderColor).toBe(colors.borderNeutral);
    expect(flat.borderBottomColor).toBe(colors.borderLipNeutral);
    expect(flat.borderBottomWidth).toBe(borderWidths.lip);
    expect(flat.borderRadius).toBe(radii.card);
  });

  it('renders IconButton with LipButton DS2 borders and no legacy shadowOffset/#18181B', () => {
    const tree = render(
      <IconButton name="volume-high" onPress={() => {}} accessibilityLabel="Nghe" testID="icon-btn" />,
    );

    const json = JSON.stringify(tree.toJSON());
    expect(json).not.toContain('shadowOffset');
    expect(json.toUpperCase()).not.toContain('#18181B');

    const btn = tree.getByTestId('icon-btn');
    const face = btn.children[0] as { props?: { style?: unknown } };
    const flat = StyleSheet.flatten(face.props?.style as StyleProp<ViewStyle>);
    expect(flat.borderColor).toBe(colors.borderNeutral);
    expect(flat.borderBottomColor).toBe(colors.borderLipNeutral);
    expect(flat.borderBottomWidth).toBe(borderWidths.lip);
    expect(flat.borderRadius).toBe(radii.button);
  });

  it('renders Total XP StatTile with tint background and WCAG >= 4.5:1 text contrast', () => {
    const tree = render(
      <StatTile label="Tổng XP" value="320" icon="sparkles" tone="reward" />,
    );

    const tile = tree.getByLabelText('Tổng XP: 320');
    const tileStyle = StyleSheet.flatten(tile.props.style);
    expect(tileStyle.backgroundColor).toBe(colors.rewardTint);

    const labelNode = tree.getByText('Tổng XP');
    const labelStyle = StyleSheet.flatten(labelNode.props.style);
    expect(
      contrastRatio(labelStyle.color as string, tileStyle.backgroundColor as string),
    ).toBeGreaterThanOrEqual(4.5);

    const valueNode = tree.getByText('320');
    const valueStyle = StyleSheet.flatten(valueNode.props.style);
    expect(
      contrastRatio(valueStyle.color as string, tileStyle.backgroundColor as string),
    ).toBeGreaterThanOrEqual(4.5);
  });
});
