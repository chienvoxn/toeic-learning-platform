import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { listCatalog, type ListCatalogParams } from '@/api/listening';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { CatalogFilters } from '@/features/listening/catalog/CatalogFilters';
import { CatalogLessonCard } from '@/features/listening/catalog/CatalogLessonCard';
import { CatalogResults, listeningCatalogKey } from '@/features/listening/catalog/CatalogResults';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';

export function ListeningCatalogPage() {
  return <WithListeningQueryClient><ListeningCatalogContent /></WithListeningQueryClient>;
}

function ListeningCatalogContent() {
  const [search, setSearch] = useState('');
  const [params, setParams] = useState<ListCatalogParams>({ page: 0 });

  useEffect(() => {
    const timer = window.setTimeout(() => {
      const q = search.trim() || undefined;
      setParams((current) => current.q === q ? current : { ...current, q, page: 0 });
    }, 300);
    return () => window.clearTimeout(timer);
  }, [search]);

  const query = useQuery({
    queryKey: [...listeningCatalogKey, params],
    queryFn: () => listCatalog(params),
    retry: false,
  });

  return (
    <div className="mx-auto max-w-7xl space-y-6 px-4 py-10 sm:px-6 lg:px-8">
      <PageHeroBanner title="Thư viện luyện nghe" description="Tìm bài luyện nghe TOEIC theo chủ đề, trình độ và nguồn video." />
      <CatalogFilters filters={{ topic: params.topic, level: params.level, source: params.source }}
        search={search} onSearchChange={setSearch}
        onFiltersChange={(filters) => setParams((current) => ({ ...current, ...filters, page: 0 }))} />
      <CatalogResults data={query.data} isLoading={query.isLoading} isError={query.isError} error={query.error}
        refetch={() => void query.refetch()} onPageChange={(page) => setParams((current) => ({ ...current, page }))}
        emptyTitle="Không tìm thấy bài nghe" emptyDescription="Hãy thử đổi từ khóa hoặc bộ lọc để xem thêm bài nghe.">
        <div className="grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
          {query.data?.items.map((lesson) => <CatalogLessonCard key={lesson.id} lesson={lesson} />)}
        </div>
      </CatalogResults>
    </div>
  );
}
