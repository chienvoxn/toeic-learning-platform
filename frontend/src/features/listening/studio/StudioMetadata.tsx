
import { z } from 'zod';
import type { FieldErrors, Resolver, UseFormReturn } from 'react-hook-form';
import { Input } from '@/components/atoms/Input';
import { Select } from '@/components/atoms/Select';
import { LEVEL_LABELS, TOPIC_LABELS } from '@/features/listening/format';

const textLength = (value: string, max: number) => !value.includes('\0') && [...value].length <= max;

export const studioMetadataSchema = z.object({
  title: z.string().trim().min(1, 'Vui lòng nhập tiêu đề bài nghe.')
    .refine((value) => textLength(value, 160), 'Tiêu đề tối đa 160 ký tự.'),
  description: z.string().refine((value) => textLength(value, 2000), 'Mô tả tối đa 2.000 ký tự.'),
  topic: z.string(),
  level: z.string(),
  rightsConfirmed: z.boolean().refine(Boolean, 'Bạn cần xác nhận quyền sử dụng nội dung.'),
});

export type StudioMetadataValues = z.infer<typeof studioMetadataSchema>;

export const resolveStudioMetadata: Resolver<StudioMetadataValues> = (values) => {
  const result = studioMetadataSchema.safeParse(values);
  if (result.success) return { values: result.data, errors: {} };

  const errors: FieldErrors<StudioMetadataValues> = {};
  for (const issue of result.error.issues) {
    const field = issue.path[0] as keyof StudioMetadataValues;
    errors[field] ??= { type: issue.code, message: issue.message };
  }
  return { values: {}, errors };
};

const options = (labels: Record<string, string>, empty: string) => [
  { value: '', label: empty },
  ...Object.entries(labels).map(([value, label]) => ({ value, label })),
];

export function StudioMetadata({ form, isPublished }: {
  form: UseFormReturn<StudioMetadataValues>;
  isPublished: boolean;
}) {
  const { register, formState: { errors } } = form;
  return (
    <div className="space-y-4">
      <Input label="Tiêu đề bài nghe" required error={errors.title?.message} {...register('title')} />
      <div className="space-y-1.5">
        <label htmlFor="studio-description" className="block text-sm font-bold">Mô tả</label>
        <textarea id="studio-description" rows={4} aria-invalid={Boolean(errors.description)}
          aria-describedby={errors.description ? 'studio-description-error' : undefined}
          className="w-full rounded-md border-[1.5px] border-border bg-surface px-3 py-2 text-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          {...register('description')} />
        {errors.description && <p id="studio-description-error" role="alert" className="text-sm font-bold">{errors.description.message}</p>}
      </div>
      <div className="grid gap-4 sm:grid-cols-2">
        <div>
          <Select label="Chủ đề" required={isPublished} aria-describedby="studio-topic-help"
            options={options(TOPIC_LABELS, 'Chọn chủ đề')} {...register('topic')} />
          <p id="studio-topic-help" className="mt-1 text-xs text-ink-muted">Cần có để xuất bản</p>
        </div>
        <div>
          <Select label="Trình độ" required={isPublished} aria-describedby="studio-level-help"
            options={options(LEVEL_LABELS, 'Chọn trình độ')} {...register('level')} />
          <p id="studio-level-help" className="mt-1 text-xs text-ink-muted">Cần có để xuất bản</p>
        </div>
      </div>
      <label className="flex items-start gap-2 rounded-md border border-border bg-muted/60 p-4 text-sm font-medium">
        <input type="checkbox" required className="mt-0.5 h-4 w-4" aria-invalid={Boolean(errors.rightsConfirmed)}
          aria-describedby={errors.rightsConfirmed ? 'studio-rights-error' : undefined} {...register('rightsConfirmed')} />
        Tôi xác nhận có quyền sử dụng nội dung này trong thư viện bài nghe.
      </label>
      {errors.rightsConfirmed && <p id="studio-rights-error" className="text-sm font-bold" role="alert">{errors.rightsConfirmed.message}</p>}
    </div>
  );
}
