import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Alert } from '@/components/molecules/Alert';
import { ExamSetConfig, type ExamSet } from './ExamSetConfig';

const catalogPath = '/ms/v1/contents/exam-sets';

export function ExamSetCatalog() {
  const [params] = useSearchParams();
  const testId = params.get('testId');
  const [page, setPage] = useState(0);
  const catalog = useQuery({
    queryKey: ['exam-sets', page],
    queryFn: () => apiRequest<{ items: ExamSet[]; totalPages: number }>(`${catalogPath}?page=${page}&size=20`),
    enabled: !testId,
  });
  const detail = useQuery({
    queryKey: ['exam-set', testId],
    queryFn: () => apiRequest<ExamSet>(`${catalogPath}/${encodeURIComponent(testId!)}`),
    enabled: Boolean(testId),
  });
  const query = testId ? detail : catalog;

  return (
    <section aria-labelledby="exam-sets-heading" className="space-y-4 min-w-0">
      <h2 id="exam-sets-heading" className="text-xl font-extrabold">Bộ đề</h2>
      {testId && <Link className="inline-block underline" to="?view=exam-sets">Về danh sách bộ đề</Link>}
      {query.isLoading && <p role="status">Đang tải bộ đề…</p>}
      {query.isError && (
        <Alert type="error">
          <p>{query.error instanceof ApiError && query.error.status === 404 && testId
            ? 'Bộ đề này không còn khả dụng.' : 'Không tải được bộ đề.'}</p>
          <Button variant="outline" onClick={() => void query.refetch()}>Thử lại</Button>
        </Alert>
      )}
      {testId && detail.data && <ExamSetConfig key={testId} examSet={detail.data} />}
      {!testId && catalog.data && (
        <>
          {catalog.data.items.length === 0 && <p>Chưa có bộ đề nào trên trang này.</p>}
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
            {catalog.data.items.map((examSet) => (
              <Card key={examSet.testId} className="min-w-0 p-4 space-y-3">
                <Badge variant="outline">{examSet.requiredPlan}</Badge>
                <h3 className="font-extrabold break-words">{examSet.title}</h3>
                <p>{examSet.totalQuestions} câu · {examSet.suggestedMinutes} phút gợi ý</p>
                <Link className="inline-block font-bold underline"
                  to={`?view=exam-sets&testId=${encodeURIComponent(examSet.testId)}`}>Cấu hình lượt thi</Link>
              </Card>
            ))}
          </div>
          {(page > 0 || catalog.data.totalPages > 1) && (
            <nav aria-label="Phân trang bộ đề" className="flex flex-wrap items-center gap-2">
              <Button variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>Trang trước</Button>
              <span>Trang {page + 1}</span>
              <Button variant="outline" disabled={page + 1 >= catalog.data.totalPages}
                onClick={() => setPage(page + 1)}>Trang sau</Button>
            </nav>
          )}
        </>
      )}
    </section>
  );
}
