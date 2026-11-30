import { PlayCircle } from 'lucide-react';
import { useParams } from 'react-router-dom';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { EmptyState } from '@/components/molecules/EmptyState';

export function ListeningPlayerPage() {
  const { lessonId } = useParams<{ lessonId: string }>();

  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title="Trình phát luyện nghe"
        description={
          lessonId
            ? `Bài nghe mã ${lessonId}`
            : 'Trình phát bài luyện nghe kèm transcript và ghi chú.'
        }
      />
      <EmptyState
        icon={PlayCircle}
        title="Đang xây dựng"
        description="Trình phát bài nghe, transcript và ghi chú đang được hoàn thiện ở bước tiếp theo."
      />
    </div>
  );
}
