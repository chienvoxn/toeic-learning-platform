import { Link } from 'react-router-dom';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { catalogActionLinkClass } from '@/features/listening/catalog/CatalogLessonCard';

export function TeacherListeningPlaceholderPage() {
  return (
    <PageHeroBanner
      title="Trình soạn bài nghe đang được hoàn thiện"
      description="Bạn có thể tiếp tục quản lý các bài nghe hiện có trong danh sách."
      actions={<Link to="/teacher/listening" className={catalogActionLinkClass}>Quay lại bài nghe</Link>}
    />
  );
}
