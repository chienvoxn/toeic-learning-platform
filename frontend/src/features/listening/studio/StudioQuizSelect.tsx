
import { useQuery } from '@tanstack/react-query';
import { Button } from '@/components/atoms/Button';
import { Select } from '@/components/atoms/Select';
import { Alert } from '@/components/molecules/Alert';
import { apiRequest } from '@/lib/api-client';
import type { CatalogLessonDetail } from '@/types/listening';
import type { OwnedQuiz } from '@/types/quiz';

export function StudioQuizSelect({ linkedQuiz, value, hiddenLink, onChange }: {
  linkedQuiz: CatalogLessonDetail['linkedQuiz'];
  value: string;
  hiddenLink: boolean;
  onChange: (id: string) => void;
}) {
  const quizzes = useQuery({
    queryKey: ['listening', 'studio', 'owned-quizzes'],
    queryFn: () => apiRequest<OwnedQuiz[]>('/ms/v1/contents/quizzes/mine'),
    retry: false,
  });
  const available = (quizzes.data ?? []).filter(
    (quiz) => quiz.status === 'PUBLISHED' && quiz.part >= 1 && quiz.part <= 4
  );
  const hidden = hiddenLink || (Boolean(linkedQuiz) && quizzes.isSuccess
    && !available.some((quiz) => quiz.id === linkedQuiz?.quizId));
  const showCurrent = value && !available.some((quiz) => quiz.id === value);

  return (
    <div className="space-y-2">
      <Select label="Quiz liên kết" value={value} onChange={(event) => onChange(event.target.value)}
        aria-describedby="studio-quiz-help">
        <option value="">Không liên kết</option>
        {showCurrent && <option value={value} disabled>
          {hidden ? 'Quiz không còn khả dụng' : linkedQuiz?.title ?? 'Quiz đã chọn'}
        </option>}
        {available.map((quiz) => <option key={quiz.id} value={quiz.id}>{quiz.title} · Phần {quiz.part}</option>)}
      </Select>
      <p id="studio-quiz-help" className="text-xs text-ink-muted">Chọn quiz đã xuất bản của bạn thuộc Phần 1 đến 4.</p>
      {quizzes.isPending && <p role="status" className="text-sm">Đang tải danh sách quiz…</p>}
      {quizzes.isError && <Alert type="warning" title="Không thể tải danh sách quiz">
        <Button type="button" size="sm" variant="outline" onClick={() => void quizzes.refetch()}>Thử tải lại quiz</Button>
      </Alert>}
      {hidden && <Alert type="warning" title="Quiz liên kết không còn khả dụng">
        <Button type="button" size="sm" variant="outline" onClick={() => onChange('')}>Gỡ liên kết</Button>
      </Alert>}
    </div>
  );
}
