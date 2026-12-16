/**
 * Design System Tokens for TOEIC Play (Expo / React Native).
 *
 * Editorial Neo-Brutalism Design System:
 * High-contrast ink (#18181B) on warm paper (#FAF9F5), crisp 1.5px/2px borders,
 * hard offset shadows without blur, and clear typographic hierarchy.
 */

export const colors = {
  // Editorial Neo-Brutalism Core Surfaces & Ink
  canvas: '#FAF9F5', // Warm paper background
  surface: '#FFFFFF', // Primary cards, inputs, modals
  subtle: '#F2EFE9', // Secondary containers, pills, inactive states
  media: '#111317', // Isolated dark container strictly for the Video Player
  inkPrimary: '#18181B', // Headings, primary text, borders, hard shadows
  inkSecondary: '#52525B', // Labels, captions, helper text
  accentPrimary: '#1D4ED8', // Primary CTA buttons, active tabs
  accentHighlight: '#FDE047', // Active transcript line highlight, tapped vocabulary word

  // Semantic SRS Rating Colors (Flashcard Footer)
  srsAgain: '#DC2626',
  srsAgainTint: '#FEF2F2',
  srsHard: '#D97706',
  srsHardTint: '#FFFBEB',
  srsGood: '#16A34A',
  srsGoodTint: '#F0FDF4',
  srsEasy: '#0284C7',
  srsEasyTint: '#F0F9FF',

  // Semantic aliases (preserving component compatibility)
  background: '#FAF9F5',
  foreground: '#18181B',
  card: '#FFFFFF',
  cardForeground: '#18181B',
  primary: '#1D4ED8',
  primaryHover: '#1E40AF',
  primaryLight: '#DBEAFE',
  primaryForeground: '#FFFFFF',
  secondary: '#FFFFFF',
  secondaryForeground: '#18181B',
  muted: '#F2EFE9',
  mutedForeground: '#52525B',
  accent: '#1D4ED8',
  accentForeground: '#FFFFFF',
  highlight: '#FDE047',
  success: '#F0FDF4',
  successForeground: '#16A34A',
  warning: '#FFFBEB',
  warningForeground: '#D97706',
  destructive: '#FEF2F2',
  destructiveForeground: '#DC2626',
  error: '#DC2626',

  // Borders & Inputs
  border: '#18181B',
  borderSubtle: '#D6D2C4',
  input: '#18181B',
  ring: '#1D4ED8',

  // Static indicator tokens (no popups/toast)
  reward: '#FDE047',
  rewardStrong: '#D97706',
  streak: '#FFFBEB',
  streakStrong: '#D97706',
  levelUp: '#DBEAFE',
  progressTrack: '#F2EFE9',
  progressFill: '#1D4ED8',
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
  huge: 44, // Minimum touch target size (44pt)
} as const;

export const radii = {
  none: 0,
  sm: 6,
  button: 10,
  input: 10,
  md: 10,
  card: 12,
  lg: 12,
  xl: 12,
  pill: 9999,
} as const;

export const fontFamilies = {
  display: 'SpaceGrotesk_700Bold',
  bodyRegular: 'PlusJakartaSans_400Regular',
  bodyMedium: 'PlusJakartaSans_500Medium',
  bodySemiBold: 'PlusJakartaSans_600SemiBold',
  mono: 'JetBrainsMono_400Regular',
} as const;

export const typography = {
  fontFamily: fontFamilies,
  fontSize: {
    xs: 13, // Caption
    caption: 13,
    sm: 13,
    md: 16, // Body
    body: 16,
    transcript: 17,
    lg: 20, // H2
    h2: 20,
    xl: 20,
    xxl: 28, // Display
    display: 28,
  },
  lineHeight: {
    xs: 18,
    caption: 18,
    sm: 18,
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
    display: -0.56, // -0.02em at 28px
    normal: 0,
  },
  fontWeight: {
    regular: '400' as const,
    medium: '500' as const,
    semibold: '600' as const,
    bold: '700' as const,
    extrabold: '700' as const,
  },
} as const;

export const borderWidths = {
  thin: 1.5,
  base: 2,
  thick: 3,
} as const;

export const shadows = {
  subtle: {
    shadowColor: colors.inkPrimary,
    shadowOffset: { width: 2, height: 2 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 0,
  },
  brutalSm: {
    shadowColor: colors.inkPrimary,
    shadowOffset: { width: 2, height: 2 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 0,
  },
  brutal: {
    shadowColor: colors.inkPrimary,
    shadowOffset: { width: 3, height: 3 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 0,
  },
  brutalLg: {
    shadowColor: colors.inkPrimary,
    shadowOffset: { width: 4, height: 4 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 0,
  },
  focusAccent: {
    shadowColor: colors.accentPrimary,
    shadowOffset: { width: 2, height: 2 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 0,
  },
} as const;

export const motion = {
  pressMs: 100,
  fastMs: 150,
  flipMs: 250,
  normalMs: 250,
  slowMs: 400,
} as const;
