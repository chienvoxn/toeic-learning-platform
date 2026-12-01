import { extractListeningErrorPayload } from '@/api/listening';
import { isAbortError } from '@/lib/upload';

const INVALID_MP4_REASONS: Record<string, string> = {
  BAD_FTYP: 'Tệp không phải định dạng MP4 hợp lệ (thiếu hoặc sai header ftyp).',
  BRAND_NOT_ALLOWED: 'Định dạng MP4 (brand) không được hệ thống hỗ trợ.',
  TRUNCATED: 'Tệp MP4 bị lỗi hoặc bị cắt cụt giữa chừng.',
  NO_MOOV: 'Tệp MP4 thiếu hộp siêu dữ liệu (moov), không thể phát.',
  NO_MDAT: 'Tệp MP4 thiếu dữ liệu hình ảnh/âm thanh (mdat).',
  TOO_MANY_BOXES: 'Cấu trúc tệp MP4 có quá nhiều hộp (box) vượt giới hạn cho phép.',
};

const STORAGE_FULL_REASONS: Record<string, string> = {
  GLOBAL_CAP: 'Dung lượng lưu trữ toàn hệ thống đã đạt giới hạn tối đa.',
  DISK_FREE: 'Máy chủ lưu trữ hiện không còn đủ dung lượng trống.',
  CLEANUP_BACKLOG: 'Hệ thống đang xử lý dọn dẹp tệp cũ, vui lòng thử lại sau ít phút.',
};

const VALIDATION_FIELD_HINTS: Record<string, string> = {
  rightsConfirmed: 'Bạn cần xác nhận quyền sử dụng nội dung trước khi tạo bài nghe.',
  title: 'Tiêu đề bài nghe không hợp lệ hoặc vượt quá 160 ký tự.',
  description: 'Mô tả bài nghe vượt quá 2.000 ký tự.',
  topic: 'Chủ đề bài nghe không hợp lệ.',
  level: 'Trình độ bài nghe không hợp lệ.',
  segments: 'Nội dung transcript không hợp lệ hoặc vượt quá giới hạn cho phép.',
  youtubeUrl: 'Đường dẫn YouTube không hợp lệ.',
  ids: 'Danh sách mã bài nghe không hợp lệ hoặc vượt quá 50 mục.',
  body: 'Nội dung ghi chú không hợp lệ hoặc vượt quá 2.000 ký tự.',
  positionMs: 'Mốc thời gian ghi chú không hợp lệ.',
  version: 'Phiên bản dữ liệu không hợp lệ.',
  page: 'Số trang truy vấn không hợp lệ.',
};

export function mapListeningErrorCode(
  code: string,
  details?: Record<string, unknown> | null
): string {
  switch (code) {
    case 'VALIDATION_FAILED': {
      const field = typeof details?.field === 'string' ? details.field : undefined;
      if (field && VALIDATION_FIELD_HINTS[field]) {
        return VALIDATION_FIELD_HINTS[field];
      }
      return 'Dữ liệu gửi lên không hợp lệ. Vui lòng kiểm tra lại thông tin đã nhập.';
    }
    case 'UNAUTHORIZED':
      return 'Phiên đăng nhập đã hết hạn hoặc không hợp lệ. Vui lòng đăng nhập lại.';
    case 'FORBIDDEN':
      return 'Bạn chưa có quyền thực hiện thao tác này. Nếu vừa được cấp quyền mới, vui lòng ĐĂNG NHẬP LẠI để làm mới phiên làm việc.';
    case 'NOT_FOUND':
      return 'Không tìm thấy nội dung yêu cầu hoặc bạn không có quyền truy cập.';
    case 'STALE_VERSION':
      return 'Dữ liệu đã được cập nhật ở nơi khác. Vui lòng tải lại trang và thử lại.';
    case 'INVALID_STATE':
      return 'Trạng thái bài nghe hiện tại không cho phép thực hiện thao tác này.';
    case 'QUOTA_EXCEEDED': {
      const limit = typeof details?.limit === 'string' ? details.limit : undefined;
      if (limit === 'VIDEO_COUNT') {
        return 'Bạn đã đạt giới hạn số lượng video tối đa cho phép.';
      }
      if (limit === 'TOTAL_BYTES') {
        return 'Bạn đã hết tổng dung lượng lưu trữ video cho phép.';
      }
      return 'Bạn đã vượt quá hạn mức lưu trữ video cho phép.';
    }
    case 'FILE_TOO_LARGE':
      return 'Kích thước tệp vượt quá giới hạn tối đa cho mỗi video.';
    case 'UNSUPPORTED_MEDIA_TYPE':
      return 'Định dạng tệp không được hỗ trợ. Vui lòng chọn tệp video MP4 hợp lệ.';
    case 'INVALID_MP4': {
      const reason = typeof details?.reason === 'string' ? details.reason : undefined;
      if (reason && INVALID_MP4_REASONS[reason]) {
        return INVALID_MP4_REASONS[reason];
      }
      return 'Cấu trúc tệp MP4 không hợp lệ hoặc không thể đọc.';
    }
    case 'SIZE_MISMATCH':
      return 'Kích thước tệp thực tế không khớp với dung lượng đã đăng ký tải lên.';
    case 'LENGTH_REQUIRED':
      return 'Thiếu thông tin kích thước tệp (Content-Length) khi tải lên.';
    case 'UPLOAD_IN_PROGRESS':
      return 'Tệp này đang được tải lên ở một tiến trình khác. Vui lòng chờ hoàn tất.';
    case 'MEDIA_ALREADY_FINALIZED':
      return 'Phiên tải lên này đã hoàn tất hoặc không còn nhận dữ liệu.';
    case 'MEDIA_NOT_READY':
      return 'Video chưa ở trạng thái sẵn sàng để gắn vào bài nghe.';
    case 'MEDIA_ALREADY_ATTACHED':
      return 'Video này đã được gắn vào một bài nghe khác.';
    case 'MEDIA_IN_USE':
      return 'Không thể xóa video vì đang được sử dụng trong một bài nghe.';
    case 'MEDIA_ATTACHED':
      return 'Video đã được gắn vào bài nghe. Vui lòng mở phát trực tiếp từ bài nghe.';
    case 'RESERVATION_EXPIRED':
      return 'Phiên giữ chỗ tải lên đã hết hạn. Vui lòng bắt đầu tải lên lại.';
    case 'LESSON_UNAVAILABLE':
      return 'Bài nghe này hiện không còn khả dụng.';
    case 'MEDIA_UNAVAILABLE':
      return 'Video của bài nghe này hiện không còn khả dụng.';
    case 'PLAYBACK_CREDENTIAL_INVALID':
      return 'Phiên phát video không hợp lệ. Vui lòng tải lại phiên phát.';
    case 'PLAYBACK_EXPIRED':
      return 'Phiên phát video đã hết hạn và cần được gia hạn.';
    case 'LIMIT_REACHED':
      return 'Bạn đã đạt giới hạn số lượng tối đa cho phép.';
    case 'YOUTUBE_DISABLED':
      return 'Tính năng bài nghe từ YouTube hiện đang tạm tắt trên hệ thống.';
    case 'INVALID_YOUTUBE_URL':
      return 'Liên kết YouTube không hợp lệ. Vui lòng sử dụng liên kết https chính thức của YouTube.';
    case 'DEPENDENCY_UNAVAILABLE':
      return 'Dịch vụ bài nghe tạm thời gián đoạn. Vui lòng thử lại sau ít phút.';
    case 'STORAGE_FULL': {
      const reason = typeof details?.reason === 'string' ? details.reason : undefined;
      if (reason && STORAGE_FULL_REASONS[reason]) {
        return STORAGE_FULL_REASONS[reason];
      }
      return 'Hệ thống lưu trữ hiện đã đầy. Vui lòng thử lại sau.';
    }
    case 'STORAGE_UNAVAILABLE':
      return 'Hệ thống lưu trữ media tạm thời không khả dụng. Vui lòng thử lại sau.';
    case 'RATE_LIMITED':
      return 'Bạn thao tác quá nhanh. Vui lòng chờ một lát rồi thử lại.';
    default:
      return 'Đã xảy ra lỗi khi xử lý yêu cầu Luyện nghe. Vui lòng thử lại sau.';
  }
}

export function isNetworkError(error: unknown): boolean {
  if (!error || typeof error !== 'object') {
    return false;
  }
  const err = error as { name?: unknown; message?: unknown };
  if (err.name === 'NetworkError') {
    return true;
  }
  return error instanceof TypeError && /fetch|network/i.test(String(err.message ?? ''));
}

export function getListeningErrorMessage(error: unknown): string {
  if (isAbortError(error)) {
    return 'Thao tác đã được hủy.';
  }
  if (isNetworkError(error)) {
    return 'Lỗi kết nối mạng hoặc hết thời gian chờ. Vui lòng kiểm tra đường truyền và thử lại.';
  }

  const payload = extractListeningErrorPayload(error);
  if (payload?.code) {
    return mapListeningErrorCode(payload.code, payload.details);
  }

  if (payload?.status !== undefined) {
    switch (payload.status) {
      case 401:
        return mapListeningErrorCode('UNAUTHORIZED');
      case 403:
        return mapListeningErrorCode('FORBIDDEN');
      case 404:
        return mapListeningErrorCode('NOT_FOUND');
      case 413:
        return mapListeningErrorCode('FILE_TOO_LARGE');
      case 415:
        return mapListeningErrorCode('UNSUPPORTED_MEDIA_TYPE');
      case 429:
        return mapListeningErrorCode('RATE_LIMITED');
      case 503:
        return mapListeningErrorCode('STORAGE_UNAVAILABLE');
      case 507:
        return mapListeningErrorCode('STORAGE_FULL');
      default:
        break;
    }
  }

  return 'Đã xảy ra lỗi không xác định. Vui lòng thử lại sau.';
}
