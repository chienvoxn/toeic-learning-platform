export const BADGE_NAMES: Record<string, string> = {
  FIRST_REVIEW: 'Lần ôn đầu tiên',
  REVIEWS_100: '100 lượt ôn tập',
  REVIEWS_1000: '1.000 lượt ôn tập',
  STREAK_3: 'Chuỗi 3 ngày',
  STREAK_7: 'Chuỗi 7 ngày',
  STREAK_30: 'Chuỗi 30 ngày',
  FIRST_LISTENING_EXERCISE: 'Bài nghe đầu tiên',
  LISTENING_10: '10 bài luyện nghe',
  DAILY_GOAL_7: '7 ngày đạt mục tiêu',
  LEVEL_5: 'Đạt cấp 5',
  LEVEL_10: 'Đạt cấp 10',
};

export function getBadgeDisplayName(code: string): string {
  return BADGE_NAMES[code] ?? code;
}
