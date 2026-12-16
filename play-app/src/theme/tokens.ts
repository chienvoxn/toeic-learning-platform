/**
 * Design System Tokens for TOEIC Play (Expo / React Native).
 *
 * SOURCE: Extracted from `frontend/src/index.css` (:root HSL variables converted to hex)
 * and `frontend/tailwind.config.ts`.
 *
 * Gamified extensions (reward, streak, levelUp, larger radii/elevations) are scoped
 * strictly to `play-app/` per G0 §0.4.
 */

export const colors = {
  // Core Surfaces & Ink (from frontend/src/index.css)
  background: '#F7F5EE', // --background: 47 36% 95%
  foreground: '#171717', // --foreground: 0 0% 9%
  card: '#FFFFFF', // --card: 0 0% 100%
  cardForeground: '#171717', // --card-foreground: 0 0% 9%

  // Brand & Semantic Accents (from frontend/src/index.css)
  primary: '#FDE047', // --primary: 50 98% 64%
  primaryHover: '#FACC15', // --primary-hover: 48 96% 56%
  primaryLight: '#FEF08A', // --primary-light: 52 98% 88%
  primaryForeground: '#171717', // --primary-foreground: 0 0% 9%

  secondary: '#B9C8FF', // --secondary: 227 100% 86%
  secondaryForeground: '#171717', // --secondary-foreground: 0 0% 9%

  muted: '#EDEAE0', // --muted: 46 27% 90%
  mutedForeground: '#525252', // --muted-foreground: 0 0% 32%

  accent: '#B9C8FF', // --accent: 227 100% 86%
  accentForeground: '#171717', // --accent-foreground: 0 0% 9%

  success: '#D5F0BE', // --success: 92 63% 84%
  successForeground: '#171717', // --success-foreground: 0 0% 9%

  warning: '#FED7AA', // --warning: 32 98% 83%
  warningForeground: '#171717', // --warning-foreground: 0 0% 9%

  destructive: '#FFA69E', // --destructive: 5 100% 81%
  destructiveForeground: '#171717', // --destructive-foreground: 0 0% 9%

  // Borders & Inputs (from frontend/src/index.css)
  border: '#171717', // --border: 0 0% 9%
  borderSubtle: '#D6D2C4', // --border-subtle: 45 18% 80%
  input: '#171717', // --input: 0 0% 9%
  ring: '#171717', // --ring: 0 0% 9%

  // Gamified Extensions (G0 §0.4)
  reward: '#FEF08A', // Warm gold tint for XP & rewards
  rewardStrong: '#FACC15', // Highlighted XP/goal completion
  streak: '#FED7AA', // Warm amber for streak flame
  streakStrong: '#F97316', // High-contrast streak icon/accent
  levelUp: '#B9C8FF', // Periwinkle burst for level-up
  progressTrack: '#EDEAE0', // Progress bar track
  progressFill: '#171717', // High-contrast progress fill
  transparent: 'transparent',
} as const;

export const spacing = {
  none: 0,
  xxs: 2,
  xs: 4,
  sm: 8,
  md: 12,
  lg: 16,
  xl: 20,
  xxl: 24,
  xxxl: 32,
  huge: 44, // Minimum touch target size (44pt per G0 §0.4)
} as const;

export const radii = {
  none: 0,
  sm: 6,
  md: 8, // --radius: 0.5rem
  lg: 12,
  xl: 16,
  xxl: 24, // Gamified large radius
  pill: 9999,
} as const;

export const typography = {
  fontSize: {
    xs: 12,
    sm: 14,
    md: 16,
    lg: 18,
    xl: 22,
    xxl: 28,
    display: 34,
  },
  lineHeight: {
    xs: 16,
    sm: 20,
    md: 24,
    lg: 26,
    xl: 28,
    xxl: 34,
    display: 40,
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
  thin: 1,
  base: 2,
  thick: 3,
} as const;

export const shadows = {
  subtle: {
    shadowColor: colors.border,
    shadowOffset: { width: 1, height: 1 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 1,
  },
  brutalSm: {
    shadowColor: colors.border,
    shadowOffset: { width: 2, height: 2 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 2,
  },
  brutal: {
    shadowColor: colors.border,
    shadowOffset: { width: 3, height: 3 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 3,
  },
  brutalLg: {
    shadowColor: colors.border,
    shadowOffset: { width: 5, height: 5 },
    shadowOpacity: 1,
    shadowRadius: 0,
    elevation: 5,
  },
} as const;

export const motion = {
  fastMs: 150,
  normalMs: 250,
  slowMs: 400,
} as const;
