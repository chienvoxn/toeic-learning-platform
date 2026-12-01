import { Card, CardContent } from '@/components/atoms/Card';
import { Input } from '@/components/atoms/Input';
import type { ListCatalogParams } from '@/api/listening';
import { LEVEL_LABELS, TOPIC_LABELS } from '@/features/listening/format';
import type { LessonLevel, LessonSourceType, LessonTopic } from '@/types/listening';

type Filters = Pick<ListCatalogParams, 'topic' | 'level' | 'source'>;

interface Props {
  filters: Filters;
  search: string;
  onFiltersChange: (filters: Filters) => void;
  onSearchChange: (search: string) => void;
}

function FilterSelect({ label, value, options, onChange }: {
  label: string;
  value?: string;
  options: Record<string, string>;
  onChange: (value: string) => void;
}) {
  return (
    <label className="block space-y-1.5 text-sm font-bold">
      <span>{label}</span>
      <select
        value={value ?? ''}
        onChange={(event) => onChange(event.target.value)}
        className="block h-10 w-full rounded-md border-[1.5px] border-border bg-surface px-3 text-sm font-normal focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <option value="">Tất cả</option>
        {Object.entries(options).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
      </select>
    </label>
  );
}

export function CatalogFilters({ filters, search, onFiltersChange, onSearchChange }: Props) {
  return (
    <Card>
      <CardContent className="grid gap-4 p-4 sm:grid-cols-2 lg:grid-cols-4">
        <Input
          label="Tìm bài nghe"
          type="search"
          placeholder="Nhập tiêu đề hoặc mô tả"
          maxLength={120}
          value={search}
          onChange={(event) => onSearchChange(event.target.value)}
        />
        <FilterSelect label="Chủ đề" value={filters.topic} options={TOPIC_LABELS}
          onChange={(value) => onFiltersChange({ ...filters, topic: (value || undefined) as LessonTopic | undefined })} />
        <FilterSelect label="Trình độ" value={filters.level} options={LEVEL_LABELS}
          onChange={(value) => onFiltersChange({ ...filters, level: (value || undefined) as LessonLevel | undefined })} />
        <FilterSelect label="Nguồn" value={filters.source} options={{ UPLOAD: 'Video MP4', YOUTUBE: 'YouTube' }}
          onChange={(value) => onFiltersChange({ ...filters, source: (value || undefined) as LessonSourceType | undefined })} />
      </CardContent>
    </Card>
  );
}
