
import { extractListeningErrorPayload } from '@/api/listening';
import { getListeningErrorMessage } from '@/features/listening/errors';

const validationMessages: Record<string, string> = {
  topic: 'Vui lòng chọn chủ đề trước khi xuất bản.',
  level: 'Vui lòng chọn trình độ trước khi xuất bản.',
  mediaId: 'Video MP4 chưa sẵn sàng. Vui lòng kiểm tra lại nguồn video.',
  sourceType: 'Vui lòng chọn nguồn video.',
  linkedQuizId: 'Vui lòng chọn lại quiz liên kết.',
};

export function getStudioError(error: unknown) {
  const payload = extractListeningErrorPayload(error);
  if (payload?.status === 403 || payload?.code === 'FORBIDDEN') {
    return 'Bạn cần quyền soạn nội dung (content:write). Hãy liên hệ quản trị viên để được cấp quyền rồi đăng nhập lại.';
  }
  switch (payload?.code) {
    case 'LINKED_QUIZ_INVALID':
      return 'Quiz liên kết không còn khả dụng. Hãy chọn quiz đã xuất bản thuộc Phần 1 đến 4 hoặc gỡ liên kết.';
    case 'SOURCE_LOCKED':
      return 'Không thể đổi video của bài đã xuất bản; hãy lưu trữ rồi tạo bài mới';
    case 'INVALID_STATE':
      return 'Trạng thái hiện tại của bài nghe không cho phép thao tác này. Hãy tải lại trang.';
    case 'LIMIT_REACHED':
      return 'Bạn đã đạt giới hạn số bài nghe trong thư viện. Hãy lưu trữ một bài trước khi tạo bài mới.';
    case 'VALIDATION_FAILED': {
      const field = payload.details?.field;
      if (typeof field === 'string' && Object.hasOwn(validationMessages, field)) {
        return validationMessages[field];
      }
      break;
    }
  }
  return getListeningErrorMessage(error);
}
