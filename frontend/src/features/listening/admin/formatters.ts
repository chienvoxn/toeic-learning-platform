import {
  LessonScope,
  LessonSourceType,
  LessonStatus,
  TakedownReasonCode,
} from '@/types/listening';

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isValidUuid(value: string): boolean {
  return UUID_REGEX.test(value.trim());
}

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes)) {
    return '—';
  }
  if (bytes === 0) {
    return '0 B';
  }
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  const index = Math.min(
    Math.floor(Math.log(Math.abs(bytes)) / Math.log(1024)),
    units.length - 1
  );
  const value = bytes / Math.pow(1024, index);
  const formatted = index === 0 ? String(Math.round(value)) : value.toFixed(value >= 100 ? 0 : 1);
  return `${formatted} ${units[index]}`;
}

export function bytesToMbInput(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined) {
    return '';
  }
  const mb = bytes / (1024 * 1024);
  return Number.isInteger(mb) ? String(mb) : mb.toFixed(2);
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return '—';
  }
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return '—';
  }
  return date.toLocaleString('vi-VN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const SCOPE_LABELS: Record<LessonScope, string> = {
  PRIVATE: 'Riêng tư',
  CATALOG: 'Thư viện công khai',
};

export const STATUS_LABELS: Record<LessonStatus, string> = {
  DRAFT: 'Bản nháp',
  PUBLISHED: 'Đã xuất bản',
  ARCHIVED: 'Đã lưu trữ',
  TAKEN_DOWN: 'Đã gỡ bài',
  DELETED: 'Đã xóa',
};

export const SOURCE_LABELS: Record<LessonSourceType, string> = {
  UPLOAD: 'Tải lên MP4',
  YOUTUBE: 'YouTube',
};

export const REASON_LABELS: Record<TakedownReasonCode, string> = {
  COPYRIGHT: 'Vi phạm bản quyền',
  ABUSE: 'Lạm dụng / nội dung không phù hợp',
  ILLEGAL: 'Nội dung vi phạm pháp luật',
  OTHER: 'Lý do khác',
};
