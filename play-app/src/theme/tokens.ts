/**
 * Design System Tokens for TOEIC Play (Expo / React Native).
 *
 * DS2 — Gamified & Playful Design System:
 * Tactile Playful Flat: clean bright off-white (#F8FAFC), crisp rounded shapes,
 * chunky 3D push-buttons with 2px border + 4px bottom lip, and zero blurry shadows.
 */

export const colors = {
  // Indigo & Mint Core Surfaces & Ink
  canvas: '#F7F8FC',
  surface: '#FFFFFF',
  subtle: '#F1F5F9',
  media: '#0F172A',
  inkPrimary: '#1E293B',
  inkSecondary: '#64748B',
  dottedUnderline: '#94A3B8',
  backdrop: 'rgba(15, 23, 42, 0.45)',
  borderNeutral: '#E2E8F0',
  borderLipNeutral: '#CBD5E1',

  // Indigo & Mint Brand & Feedback Palette (Fill / Lip / Tint)
  brandPrimary: '#4F46E5',
  brandPrimaryLip: '#4338CA',
  brandSecondary: '#2DD4BF',
  brandSecondaryLip: '#0D9488',
  accentReward: '#F59E0B',
  accentRewardLip: '#D97706',
  accentRewardTint: '#FEF3C7',
  accentDanger: '#EF4444',
  accentDangerLip: '#DC2626',
  accentDangerTint: '#FEE2E2',
  accentBonus: '#8B5CF6',
  accentBonusLip: '#7C3AED',
  accentBonusTint: '#F3E8FF',

  // Semantic SRS Rating Colors (Flashcard Footer)
  srsAgain: '#EF4444',
  srsAgainLip: '#DC2626',
  srsAgainTint: '#FEE2E2',
  srsHard: '#F59E0B',
  srsHardLip: '#D97706',
  srsHardTint: '#FEF3C7',
  srsGood: '#22C55E',
  srsGoodLip: '#16A34A',
  srsGoodTint: '#DCFCE7',
  srsEasy: '#0EA5E9',
  srsEasyLip: '#0284C7',
  srsEasyTint: '#E0F2FE',

  // Semantic aliases (preserving component compatibility)
  accentPrimary: '#4F46E5',
  accentHighlight: '#FEF3C7',
  background: '#F7F8FC',
  foreground: '#1E293B',
  card: '#FFFFFF',
  cardForeground: '#1E293B',
  primary: '#4F46E5',
  primaryHover: '#4338CA',
  primaryLight: '#818CF8',
  primarySurface: '#E8E7FF',
  primaryForeground: '#FFFFFF',
  secondary: '#FFFFFF',
  secondaryForeground: '#4F46E5',
  muted: '#F1F5F9',
  mutedForeground: '#64748B',
  accent: '#2DD4BF',
  accentSurface: '#CCFBF1',
  accentForeground: '#1E293B',
  highlight: '#FEF3C7',
  success: '#DCFCE7',
  successForeground: '#166534',
  warning: '#FEF3C7',
  warningForeground: '#92400E',
  destructive: '#FEE2E2',
  destructiveForeground: '#991B1B',
  error: '#EF4444',

  // Borders & Inputs
  border: '#E2E8F0',
  borderSubtle: '#E2E8F0',
  input: '#E2E8F0',
  ring: '#4F46E5',

  // Gamification & Progress
  reward: '#F59E0B',
  rewardStrong: '#D97706',
  rewardTint: '#FEF3C7',
  streak: '#FEF3C7',
  streakStrong: '#D97706',
  levelUp: '#E8E7FF',
  progressTrack: '#E2E8F0',
  progressFill: '#4F46E5',
  progressSheen: 'rgba(255,255,255,0.3)',
  transparent: 'transparent',
} as const;

export const spacing = {
  none: 0,
  xs: 4,
  sm: 8,
  md: 12,
  lg: 16,
  xl: 20,
  xxl: 24,
  xxxl: 32,
  screenPaddingHorizontal: 20,
  huge: 48, // Minimum touch target size (48x48px)
} as const;

export const radii = {
  none: 0,
  sm: 8,
  button: 16,
  input: 16,
  md: 16,
  card: 24,
  sheet: 24,
  lg: 24,
  xl: 24,
  pill: 9999,
} as const;

export const fontFamilies = {
  display: 'Nunito_800ExtraBold',
  heading: 'Nunito_700Bold',
  button: 'Nunito_800ExtraBold',
  bodyRegular: 'PlusJakartaSans_400Regular',
  bodyMedium: 'PlusJakartaSans_500Medium',
  bodySemiBold: 'PlusJakartaSans_600SemiBold',
  mono: 'JetBrainsMono_500Medium',
} as const;

export const typography = {
  fontFamily: fontFamilies,
  fontSize: {
    xs: 13, // Caption
    caption: 13,
    sm: 13,
    button: 15,
    md: 16, // Body
    body: 16,
    transcript: 17,
    lg: 20, // H2
    h2: 20,
    xl: 20,
    xxl: 28, // Display
    display: 28,
    flashcardWord: 30,
  },
  lineHeight: {
    xs: 18,
    caption: 18,
    sm: 18,
    button: 20,
    md: 24,
    body: 24,
    transcript: 28,
    lg: 26,
    h2: 26,
    xl: 26,
    xxl: 34,
    display: 34,
  },
  letterSpacing: {
    display: -0.28,
    button: 0.6, // +0.04em at 15px
    normal: 0,
  },
  fontWeight: {
    regular: '400' as const,
    medium: '500' as const,
    semibold: '600' as const,
    bold: '700' as const,
    extrabold: '800' as const,
  },
} as const;

export const borderWidths = {
  thin: 1.5,
  base: 2,
  lip: 4,
  lipPressed: 2,
  thick: 4,
} as const;

// Kept as flat zero-blur elevation aliases for backward compatibility
export const shadows = {
  subtle: {
    elevation: 0,
  },
  brutalSm: {
    elevation: 0,
  },
  brutal: {
    elevation: 0,
  },
  brutalLg: {
    elevation: 0,
  },
  focusAccent: {
    elevation: 0,
  },
} as const;

export const motion = {
  pressMs: 80,
  fastMs: 150,
  flipMs: 260,
  normalMs: 260,
  slowMs: 400,
} as const;

