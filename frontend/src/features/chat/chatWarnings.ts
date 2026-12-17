export const WARNING_LABELS_VI: Record<string, string> = {
  LEARNER_ONLY: 'Tra từ trong kho hiện chỉ dành cho tài khoản học viên',
  SOURCE_UNAVAILABLE:
    'Một số dịch vụ tra cứu đang tạm gián đoạn, kết quả có thể chưa đầy đủ',
  FEATURE_DISABLED: 'Tính năng này đang tạm tắt và sẽ sớm được mở',
  CITATION_REMOVED:
    'Một số trích dẫn không thuộc ngữ cảnh kiểm chứng đã được lược bỏ',
};

export function formatChatWarning(code: string): string {
  return (
    WARNING_LABELS_VI[code] ||
    'Lưu ý: Một phần dữ liệu tham khảo chưa thể tải đầy đủ'
  );
}
