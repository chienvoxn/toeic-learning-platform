import { ApiClientError } from '@/api/types';

export const DECK_CATEGORIES = [
  'BUSINESS',
  'OFFICE',
  'TRAVEL',
  'SHOPPING',
  'FINANCE',
  'OTHER',
] as const;

export const CEFR_LEVELS = ['A1', 'A2', 'B1', 'B2', 'C1', 'C2'] as const;

export const DECK_FIELD_LIMITS = {
  title: 160,
  description: 500,
  cefrLevel: 10,
} as const;

export const CARD_FIELD_LIMITS = {
  englishWord: 120,
  ipa: 120,
  partOfSpeech: 32,
  vietnameseMeaning: 300,
  exampleSentenceEn: 500,
  exampleSentenceVi: 500,
  toeicTip: 400,
} as const;

// Control characters (0x00-0x1F, 0x7F) excluding normal newline/tab if needed,
// but plain text single/multi-line should reject ASCII control chars.
const CONTROL_CHAR_REGEX = /[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]/;
const HTML_BRACKET_REGEX = /[<>]/;

export function validatePlainText(
  value: string,
  fieldLabel: string,
  maxLength: number,
  required = false
): string | null {
  const trimmed = value.trim();
  if (required && trimmed.length === 0) {
    return `${fieldLabel} là bắt buộc.`;
  }
  if (trimmed.length > maxLength) {
    return `${fieldLabel} tối đa ${maxLength} ký tự.`;
  }
  if (HTML_BRACKET_REGEX.test(value)) {
    return `${fieldLabel} không được chứa ký tự '<' hoặc '>'.`;
  }
  if (CONTROL_CHAR_REGEX.test(value)) {
    return `${fieldLabel} không được chứa ký tự điều khiển.`;
  }
  return null;
}

export function formatVocabularyError(error: unknown): string {
  if (!(error instanceof ApiClientError)) {
    return 'Đã xảy ra lỗi không xác định. Vui lòng thử lại.';
  }

  if (error.status === 401) {
    return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
  }
  if (error.status === 403) {
    return 'Bạn không có quyền thực hiện thao tác này.';
  }
  if (error.status === 404 || error.code === 'DECK_NOT_FOUND' || error.code === 'CARD_NOT_FOUND') {
    return 'Không tìm thấy bộ từ hoặc thẻ từ vựng.';
  }
  if (error.code === 'STALE_VERSION') {
    return 'Dữ liệu đã được cập nhật ở nơi khác. Hệ thống đã tải lại phiên bản mới nhất, vui lòng kiểm tra và thử lại.';
  }
  if (error.code === 'QUOTA_EXCEEDED') {
    const details = error.details as { limit?: number; current?: number } | undefined;
    if (details && typeof details.limit === 'number' && typeof details.current === 'number') {
      return `Bạn đã đạt giới hạn tối đa (${details.current}/${details.limit}).`;
    }
    return 'Bạn đã đạt giới hạn số lượng cho phép.';
  }
  if (error.status === 428) {
    return 'Thiếu thông tin phiên bản (If-Match). Vui lòng tải lại và thử lại.';
  }
  if (error.status === 429) {
    return 'Bạn thao tác quá nhanh. Vui lòng đợi một lát rồi thử lại.';
  }
  if (error.status === 503) {
    return 'Dịch vụ tạm thời gián đoạn. Vui lòng thử lại sau.';
  }
  if (error.code === 'INVALID_STATE_TRANSITION') {
    return 'Không thể chuyển trạng thái bộ từ ở trạng thái hiện tại.';
  }
  if (error.code === 'RESTORE_WINDOW_EXPIRED') {
    return 'Đã quá hạn 30 ngày để khôi phục bộ từ này.';
  }
  if (error.code === 'VALIDATION_ERROR') {
    return error.message || 'Dữ liệu nhập vào chưa hợp lệ.';
  }

  return error.message || 'Yêu cầu thất bại. Vui lòng thử lại.';
}
