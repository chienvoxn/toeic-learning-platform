import { ExamUploadError } from '@/api/examImport';
import { NetworkError } from '@/lib/upload';
import { ApiError } from '@/types/api';
import type { ImportErrorCode, ImportItemCode, ImportState, ResultRef } from '@/types/examImport';

interface ImportErrorBody {
  code: string;
  message: string;
  retryable: boolean;
  details?: {
    importId?: string;
    resultRefs?: ResultRef[];
    retryAfterSeconds?: number;
    state?: ImportState;
    field?: string;
  };
}

const messages = {
  IMPORT_DISABLED: 'Tính năng nhập gói đang tắt.',
  IMPORT_NOT_FOUND: 'Không tìm thấy gói nhập hoặc gói không thuộc tài khoản của bạn.',
  INVALID_PARAMETER: 'Đề hoặc trang xem trước không hợp lệ. Hãy mở lại bản xem trước.',
  IMPORT_NOT_A_PACKAGE: 'Tệp không phải là gói ZIP hợp lệ.',
  IMPORT_ARCHIVE_UNSAFE: 'Gói ZIP không đáp ứng yêu cầu an toàn.',
  IMPORT_PACKAGE_TOO_LARGE: 'Gói đề thi vượt quá 20 MiB.',
  IMPORT_ACTIVE_LIMIT: 'Bạn đã đạt giới hạn gói đang xử lý.',
  IMPORT_BUSY: 'Hệ thống đang bận. Vui lòng thử lại sau.',
  IMPORT_ALREADY_COMMITTED: 'Gói này đã được nhập.',
  IMPORT_IN_PROGRESS: 'Gói đang được xử lý. Hãy tải lại trạng thái.',
  IMPORT_STATE_INVALID: 'Trạng thái gói đã thay đổi. Hãy tải lại trạng thái.',
  IMPORT_EXPIRED: 'Gói đã hết hạn. Hãy tải gói lên lại.',
  DEPENDENCY_UNAVAILABLE: 'Dịch vụ tạm thời không khả dụng. Vui lòng thử lại.',
  INSUFFICIENT_STORAGE: 'Máy chủ thiếu dung lượng lưu trữ. Vui lòng thử lại sau.',
} satisfies Record<ImportErrorCode, string>;

const itemMessages = {
  ITEM_DUPLICATE_ID: 'Mã câu hỏi bị trùng.',
  ITEM_DUPLICATE_CONTENT: 'Nội dung câu hỏi bị trùng.',
  ITEM_ANSWER_INVALID: 'Đáp án của câu hỏi không hợp lệ.',
  ITEM_OPTIONS_INVALID: 'Các lựa chọn của câu hỏi không hợp lệ.',
  ITEM_GROUP_INCONSISTENT: 'Các câu hỏi trong nhóm không nhất quán.',
  ITEM_PASSAGE_MISSING: 'Thiếu đoạn văn của câu hỏi.',
  ITEM_MEDIA_MISSING: 'Thiếu tệp đính kèm.',
  ITEM_MEDIA_INVALID: 'Tệp đính kèm không hợp lệ.',
  ITEM_EXPLANATION_MISSING: 'Thiếu giải thích tiếng Việt hoặc tiếng Anh. Cần bổ sung trước khi xuất bản.',
  ITEM_THIRD_PARTY: 'Nội dung thuộc bên thứ ba.',
  ITEM_LICENSE_UNKNOWN: 'Chưa xác định được giấy phép sử dụng.',
  FIELD_UNSUPPORTED: 'Gói chứa trường chưa được hỗ trợ.',
  SOURCE_NOT_APPROVED: 'Nguồn nội dung chưa được duyệt.',
  SOURCE_MISMATCH: 'Thông tin nguồn không khớp với hồ sơ đã duyệt.',
} satisfies Record<ImportItemCode, string>;

export function importItemMessage(code: string) {
  return Object.hasOwn(itemMessages, code)
    ? itemMessages[code as ImportItemCode]
    : 'Mục này có vấn đề cần kiểm tra.';
}

export function examImportProblem(error: unknown) {
  const fallback = 'Không thể hoàn tất thao tác nhập gói.';
  if (error instanceof NetworkError || error instanceof TypeError) {
    return { message: 'Mất kết nối. Vui lòng thử lại.', retry: true };
  }
  if (!(error instanceof ApiError)) return { message: fallback, retry: false };
  const { status, details } = error;
  const retryAfter = error instanceof ExamUploadError ? error.retryAfter : null;
  const body = details && typeof details === 'object' ? details as Partial<ImportErrorBody> : undefined;
  const code = body?.code;
  const alreadyCommitted = code === 'IMPORT_ALREADY_COMMITTED' && status === 409 && body?.details?.importId
    && Array.isArray(body.details.resultRefs)
    ? { importId: body.details.importId, resultRefs: body.details.resultRefs }
    : undefined;
  const knownCode = typeof code === 'string' && Object.hasOwn(messages, code);
  const statusMessages: Record<number, string> = {
    401: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.',
    403: 'Bạn không có quyền thực hiện thao tác này.',
    404: 'Không tìm thấy gói nhập hoặc gói không thuộc tài khoản của bạn.',
    413: messages.IMPORT_PACKAGE_TOO_LARGE,
    410: messages.IMPORT_EXPIRED,
  };
  const message = status === 401 || status === 403
    ? statusMessages[status]
    : knownCode ? messages[code as ImportErrorCode] : statusMessages[status] ?? fallback;
  const seconds = retryAfter && /^\d+$/.test(retryAfter)
    ? Number(retryAfter)
    : retryAfter ? Math.ceil((Date.parse(retryAfter) - Date.now()) / 1000) : body?.details?.retryAfterSeconds;
  return {
    message,
    code: knownCode ? code as ImportErrorCode : undefined,
    status,
    retry: body?.retryable ?? (status === 429 || status === 503 || status === 507),
    waitSeconds: status === 429 && seconds !== undefined && Number.isFinite(seconds) ? Math.max(0, seconds) : undefined,
    alreadyCommitted,
  };
}
