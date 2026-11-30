import { YoutubeEmbedReason } from '@/types/listening';

export const TOPIC_LABELS: Record<string, string> = {
  BUSINESS: 'Kinh doanh',
  TRAVEL: 'Du lịch',
  OFFICE: 'Văn phòng',
  DAILY_LIFE: 'Đời sống',
  TECHNOLOGY: 'Công nghệ',
  HEALTH: 'Sức khỏe',
  EDUCATION: 'Giáo dục',
  OTHER: 'Khác',
};

export const LEVEL_LABELS: Record<string, string> = {
  BEGINNER: 'Cơ bản (< 450)',
  INTERMEDIATE: 'Trung cấp (450–750)',
  ADVANCED: 'Nâng cao (> 750)',
};

export const YOUTUBE_UNEMBEDDABLE_MESSAGES: Record<YoutubeEmbedReason | string, string> = {
  MADE_FOR_KIDS:
    'Video này được gắn nhãn dành cho trẻ em (Made for Kids) nên không nhúng phát trực tiếp tại đây. Bạn vẫn có thể mở trực tiếp trên YouTube.',
  NOT_EMBEDDABLE:
    'Chủ sở hữu video không cho phép nhúng phát trên trang ngoài. Vui lòng mở trực tiếp trên YouTube.',
  UNAVAILABLE:
    'Video YouTube hiện không khả dụng hoặc đã bị đặt riêng tư.',
  STATUS_UNKNOWN:
    'Hệ thống chưa xác minh được trạng thái nhúng của video YouTube (tính năng YouTube có thể đang tắt hoặc API tạm thời gián đoạn). Bạn vẫn có thể mở liên kết trên YouTube.',
};

export function getYoutubeUnembeddableMessage(reason?: YoutubeEmbedReason | string | null): string {
  if (reason && YOUTUBE_UNEMBEDDABLE_MESSAGES[reason]) {
    return YOUTUBE_UNEMBEDDABLE_MESSAGES[reason];
  }
  return YOUTUBE_UNEMBEDDABLE_MESSAGES.STATUS_UNKNOWN;
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) {
    return '0 B';
  }
  const units = ['B', 'KB', 'MB', 'GB'] as const;
  let value = bytes;
  let unitIndex = 0;
  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024;
    unitIndex += 1;
  }
  const decimals = unitIndex === 0 ? 0 : value >= 100 ? 0 : value >= 10 ? 1 : 2;
  return `${value.toFixed(decimals)} ${units[unitIndex]}`;
}

export function formatTimeSeconds(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) {
    return '00:00';
  }
  const totalSeconds = Math.floor(seconds);
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const secs = totalSeconds % 60;
  const mm = String(minutes).padStart(2, '0');
  const ss = String(secs).padStart(2, '0');
  if (hours > 0) {
    return `${hours}:${mm}:${ss}`;
  }
  return `${mm}:${ss}`;
}

export function formatTimeMs(ms: number): string {
  if (!Number.isFinite(ms) || ms < 0) {
    return '00:00';
  }
  return formatTimeSeconds(ms / 1000);
}

export function formatListeningDate(isoDate: string): string {
  const parsed = Date.parse(isoDate);
  if (Number.isNaN(parsed)) {
    return isoDate;
  }
  return new Intl.DateTimeFormat('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(parsed));
}
