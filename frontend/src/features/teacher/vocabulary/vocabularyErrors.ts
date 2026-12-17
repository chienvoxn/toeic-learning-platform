import { ApiError } from '@/types/api';

export interface FormattedVocabularyError {
  message: string;
  isUnauthorized: boolean;
  isStaleVersion: boolean;
  code?: string;
}

interface ErrorBody {
  code?: string;
  message?: string;
  details?: Record<string, unknown>;
}

function extractErrorBody(error: ApiError): ErrorBody {
  if (error.details && typeof error.details === 'object') {
    return error.details as ErrorBody;
  }
  return {};
}

export function formatVocabularyError(error: unknown): FormattedVocabularyError {
  if (!(error instanceof ApiError)) {
    return {
      message: 'Đã xảy ra lỗi không mong muốn. Vui lòng thử lại sau.',
      isUnauthorized: false,
      isStaleVersion: false,
    };
  }

  const body = extractErrorBody(error);
  const code = body.code;

  if (error.status === 401) {
    return {
      message: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục.',
      isUnauthorized: true,
      isStaleVersion: false,
      code,
    };
  }

  if (error.status === 403 || code === 'PUBLISH_NOT_ALLOWED') {
    return {
      message:
        code === 'PUBLISH_NOT_ALLOWED'
          ? 'Bạn không có quyền đăng công khai bộ từ vựng này.'
          : 'Bạn không có quyền thực hiện thao tác này.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (error.status === 404 || code === 'DECK_NOT_FOUND' || code === 'CARD_NOT_FOUND') {
    return {
      message:
        code === 'CARD_NOT_FOUND'
          ? 'Không tìm thấy thẻ từ vựng này.'
          : 'Không tìm thấy bộ từ vựng hoặc bạn không có quyền truy cập.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (error.status === 428) {
    return {
      message: 'Thiếu thông tin phiên bản dữ liệu (If-Match). Vui lòng tải lại trang và thử lại.',
      isUnauthorized: false,
      isStaleVersion: true,
      code,
    };
  }

  if (code === 'STALE_VERSION' || error.status === 409 && !code) {
    return {
      message: 'Bộ từ vựng đã được cập nhật ở nơi khác. Vui lòng tải lại dữ liệu mới nhất trước khi lưu.',
      isUnauthorized: false,
      isStaleVersion: true,
      code: code ?? 'STALE_VERSION',
    };
  }

  if (code === 'QUOTA_EXCEEDED') {
    const limit = body.details?.limit;
    const current = body.details?.current;
    const quotaText =
      limit !== undefined && current !== undefined
        ? ` (${String(current)}/${String(limit)})`
        : '';
    return {
      message: `Bạn đã đạt giới hạn hạn mức cho phép${quotaText}.`,
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'DECK_EMPTY') {
    return {
      message: 'Bộ từ vựng phải có ít nhất 1 thẻ chưa xóa trước khi đăng công khai.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'LICENSE_REQUIRED') {
    return {
      message: 'Vui lòng chọn giấy phép hợp lệ trước khi đăng công khai.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'RIGHTS_NOT_CONFIRMED') {
    return {
      message: 'Vui lòng tích xác nhận bạn có quyền sử dụng và chia sẻ nội dung này.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'COPY_NOT_PUBLISHABLE') {
    return {
      message: 'Bộ từ vựng sao chép không thể đăng công khai lại.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'RESTORE_WINDOW_EXPIRED') {
    return {
      message: 'Đã quá thời hạn 30 ngày để khôi phục bộ từ vựng này.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'INVALID_STATE_TRANSITION') {
    return {
      message: 'Không thể chuyển trạng thái bộ từ vựng từ trạng thái hiện tại.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'RESTORE_AS_REQUIRED') {
    return {
      message: 'Vui lòng chọn trạng thái hiển thị khi khôi phục (Công khai hoặc Riêng tư).',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (code === 'VALIDATION_ERROR' || error.status === 400) {
    return {
      message: 'Dữ liệu nhập chưa hợp lệ. Vui lòng kiểm tra lại các trường thông tin.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (error.status === 429) {
    return {
      message: 'Bạn thao tác quá nhanh. Vui lòng đợi một lát rồi thử lại.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  if (error.status >= 500) {
    return {
      message: 'Hệ thống đang gặp sự cố tạm thời. Vui lòng thử lại sau.',
      isUnauthorized: false,
      isStaleVersion: false,
      code,
    };
  }

  return {
    message: 'Không thể hoàn thành thao tác. Vui lòng thử lại.',
    isUnauthorized: false,
    isStaleVersion: false,
    code,
  };
}
