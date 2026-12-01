import { extractExerciseAttemptError } from '@/api/listeningExercises';

interface AttemptErrorAlertProps {
  error: unknown;
  onRetry?: () => void;
  onRestart?: () => void;
}

export function AttemptErrorAlert({ error, onRetry, onRestart }: AttemptErrorAlertProps) {
  const { status, code, message, retryAfterSeconds } = extractExerciseAttemptError(error);

  let title = 'Không thể thực hiện yêu cầu';
  let description = message || 'Đã xảy ra lỗi không xác định. Vui lòng thử lại.';

  if (status === 401) {
    title = 'Phiên đăng nhập đã hết hạn';
    description = 'Vui lòng đăng nhập lại để tiếp tục.';
  } else if (status === 404) {
    title = 'Không tìm thấy nội dung';
    description = 'Bài nghe hoặc lần làm bài không còn tồn tại hoặc bạn không có quyền truy cập.';
  } else if (status === 429 || code === 'RATE_LIMITED') {
    title = 'Quá giới hạn lượt làm bài';
    description =
      retryAfterSeconds !== undefined
        ? `Bạn đã tạo quá nhiều lần làm bài. Vui lòng thử lại sau ${retryAfterSeconds} giây.`
        : 'Bạn đã tạo quá nhiều lần làm bài. Vui lòng thử lại sau ít phút.';
  } else if (status === 503 || code === 'DEPENDENCY_UNAVAILABLE') {
    title = 'Dịch vụ tạm thời gián đoạn';
    description = 'Hệ thống nội dung chưa phản hồi. Vui lòng thử lại sau.';
  } else if (status === 409 && code === 'ATTEMPT_EXPIRED') {
    title = 'Lần làm bài đã hết hạn';
    description = 'Lần làm đã hết hạn, hãy bắt đầu lại.';
  } else if (status === 409 && code === 'ALREADY_SUBMITTED') {
    title = 'Bài làm đã được nộp';
    description = 'Lần làm bài này đã được nộp trước đó.';
  } else if (status === 413 || code === 'PAYLOAD_TOO_LARGE') {
    title = 'Dữ liệu quá lớn';
    description = 'Dữ liệu nộp bài vượt quá giới hạn cho phép (16 KiB).';
  } else if (status === 400) {
    title = 'Dữ liệu không hợp lệ';
    description = message || 'Vui lòng kiểm tra lại thông tin và thử lại.';
  }

  return (
    <div
      role="alert"
      className="rounded-lg border-2 border-red-600 bg-red-50 p-4 text-red-900"
    >
      <p className="font-bold">{title}</p>
      <p className="mt-1 text-sm">{description}</p>
      <div className="mt-3 flex flex-wrap gap-2">
        {code === 'ATTEMPT_EXPIRED' && onRestart && (
          <button
            type="button"
            onClick={onRestart}
            className="rounded-md border-2 border-border bg-primary px-3 py-1.5 text-sm font-bold text-primary-foreground hover:bg-primary-hover"
          >
            Bắt đầu lại
          </button>
        )}
        {onRetry && code !== 'ATTEMPT_EXPIRED' && (
          <button
            type="button"
            onClick={onRetry}
            className="rounded-md border-2 border-border bg-white px-3 py-1.5 text-sm font-semibold hover:bg-slate-100"
          >
            Thử lại
          </button>
        )}
      </div>
    </div>
  );
}
