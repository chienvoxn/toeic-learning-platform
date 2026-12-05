import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { listCatalog, type ListCatalogParams } from '@/api/listening';
import { CatalogFilters } from '@/features/listening/catalog/CatalogFilters';
import { CatalogLessonCard } from '@/features/listening/catalog/CatalogLessonCard';
import { CatalogResults, listeningCatalogKey } from '@/features/listening/catalog/CatalogResults';

export function LearnerCatalogTab() {
  const [search, setSearch] = useState('');
  const [params, setParams] = useState<ListCatalogParams>({ page: 0 });

  useEffect(() => {
    const timer = window.setTimeout(() => {
      const q = search.trim() || undefined;
      setParams((current) => (current.q === q ? current : { ...current, q, page: 0 }));
    }, 300);
    return () => window.clearTimeout(timer);
  }, [search]);

  const query = useQuery({
    queryKey: [...listeningCatalogKey, params],
    queryFn: () => listCatalog(params),
    retry: false,
  });

  return (
    <div className="space-y-6">
      <CatalogFilters
        filters={{ topic: params.topic, level: params.level, source: params.source }}
        search={search}
        onSearchChange={setSearch}
        onFiltersChange={(filters) => setParams((current) => ({ ...current, ...filters, page: 0 }))}
      />
      <CatalogResults
        data={query.data}
        isLoading={query.isLoading}
        isError={query.isError}
        error={query.error}
        refetch={() => void query.refetch()}
        onPageChange={(page) => setParams((current) => ({ ...current, page }))}
        emptyTitle="Chưa có bài nghe nào được xuất bản."
        emptyDescription="Hãy thử đổi từ khóa hoặc bộ lọc, hoặc quay lại sau khi giảng viên xuất bản bài nghe mới."
      >
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5">
          {query.data?.items.map((lesson) => (
            <CatalogLessonCard
              key={lesson.id}
              lesson={lesson}
              lessonPathPrefix="/learner/listening"
            />
          ))}
        </div>
      </CatalogResults>
    </div>
  );
}
