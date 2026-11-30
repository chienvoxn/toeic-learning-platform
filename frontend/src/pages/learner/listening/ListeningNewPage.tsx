import { UploadCloud } from 'lucide-react';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { EmptyState } from '@/components/molecules/EmptyState';

export function ListeningNewPage() {
  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title="Thêm bài luyện nghe mới"
        description="Tải lên video MP4 cá nhân hoặc thêm liên kết YouTube."
      />
      <EmptyState
        icon={UploadCloud}
        title="Đang xây dựng"
        description="Biểu mẫu tạo bài luyện nghe mới đang được hoàn thiện ở bước tiếp theo."
      />
    </div>
  );
}
