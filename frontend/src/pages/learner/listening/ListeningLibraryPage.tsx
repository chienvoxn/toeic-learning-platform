import { Headphones } from 'lucide-react';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { EmptyState } from '@/components/molecules/EmptyState';

export function ListeningLibraryPage() {
  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title="Luyện nghe"
        description="Không gian quản lý video và bài luyện nghe cá nhân."
      />
      <EmptyState
        icon={Headphones}
        title="Đang xây dựng"
        description="Giao diện thư viện bài nghe cá nhân đang được hoàn thiện ở bước tiếp theo."
      />
    </div>
  );
}
