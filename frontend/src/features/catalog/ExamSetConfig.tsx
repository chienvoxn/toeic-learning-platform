import { useRef } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { useAuth } from '@/features/auth/AuthContext';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';
import { AttemptView } from '@/types/attempt';
import { MembershipView } from '@/types/membership';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { Alert } from '@/components/molecules/Alert';

export interface ExamSet {
  testId: string;
  title: string;
  slug: string;
  tier: 'FREE' | 'PRO';
  revision: number;
  requiredPlan: 'FREE' | 'PRO';
  totalQuestions: number;
  suggestedMinutes: number;
  parts: { part: number; questionCount: number; suggestedMinutes: number }[];
}

const configSchema = z.object({
  mode: z.enum(['FULL', 'PART']),
  parts: z.array(z.number().int().min(1).max(7)),
  durationMinutes: z.number({ error: 'Nhập thời gian từ 5 đến 120 phút.' })
    .refine((minutes) => minutes >= 5 && minutes <= 120 && minutes % 5 === 0,
      'Nhập thời gian từ 5 đến 120 phút, theo bước 5 phút.'),
}).refine(({ mode, parts }) => mode === 'FULL' || parts.length > 0, {
  path: ['parts'],
  message: 'Chọn ít nhất một Part.',
});

type Config = z.infer<typeof configSchema>;
const allParts = [1, 2, 3, 4, 5, 6, 7];
const clampMinutes = (minutes: number) => Math.min(120, Math.max(5, minutes));

function newStartKey() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

function startError(error: Error) {
  if (error instanceof ApiError) {
    if (error.status === 403) return 'Bạn cần gói phù hợp và quyền làm bài để bắt đầu bộ đề này.';
    if (error.status === 429) return 'Bạn đã hết lượt luyện thi hôm nay.';
    if (error.status === 404) return 'Bộ đề này không còn khả dụng.';
  }
  return 'Không thể bắt đầu lượt thi. Vui lòng thử lại.';
}

export function ExamSetConfig({ examSet }: { examSet: ExamSet }) {
  const { isAuthenticated } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const client = useQueryClient();
  const retryKey = useRef<{ body: string; key: string } | null>(null);
  const starting = useRef(false);
  const { register, watch, setValue, clearErrors, handleSubmit, formState: { errors } } = useForm<Config>({
    resolver: (values) => {
      const result = configSchema.safeParse(values);
      if (result.success) return { values: result.data, errors: {} };
      const fields = Object.entries(z.flattenError(result.error).fieldErrors);
      const errors = Object.fromEntries(fields.map(([name, [message]]) => [name, { type: 'validate', message }]));
      return { values: {}, errors };
    },
    defaultValues: { mode: 'FULL', parts: [], durationMinutes: 120 },
    mode: 'onChange',
  });
  const { mode, parts, durationMinutes } = watch();
  const selectedParts = mode === 'FULL' ? allParts : parts;
  const selected = examSet.parts.filter(({ part }) => selectedParts.includes(part));
  const questionCount = selected.reduce((sum, part) => sum + part.questionCount, 0);
  const suggested = clampMinutes(Math.ceil(selected.reduce((sum, part) => sum + part.suggestedMinutes, 0) / 5) * 5);
  const listeningMinutes = selected.reduce((sum, part) => sum + (part.part <= 4 ? part.suggestedMinutes : 0), 0);
  const attempts = useQuery({
    queryKey: ['learner-attempts'],
    queryFn: () => apiRequest<AttemptView[]>('/ms/v1/attempts'),
    enabled: isAuthenticated,
  });
  const membership = useQuery({
    queryKey: ['learner-membership'],
    queryFn: () => apiRequest<MembershipView>('/api/v1/memberships/me'),
    enabled: isAuthenticated,
  });
  const today = new Date().toISOString().slice(0, 10);
  const limit = membership.data?.maxPracticePerDay;
  const used = attempts.data?.filter(({ createdAt }) => createdAt.slice(0, 10) === today).length;

  const start = useMutation({
    mutationFn: ({ body, key }: { body: string; key: string }) =>
      apiRequest<{ id: string }>('/ms/v1/attempts', {
        method: 'POST', body, headers: { 'Idempotency-Key': key },
      }),
    onSuccess: ({ id }) => {
      retryKey.current = null;
      void client.invalidateQueries({ queryKey: ['learner-attempts'] });
      navigate(`/exam/${encodeURIComponent(id)}`);
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status < 500 && error.status !== 408) {
        retryKey.current = null;
        if (error.status === 401) login();
        if (error.status === 429) void attempts.refetch();
      }
    },
    onSettled: () => { starting.current = false; },
  });

  function login() {
    navigate(`/login?redirect=${encodeURIComponent(location.pathname + location.search)}`);
  }

  const submit = handleSubmit((config) => {
    if (!isAuthenticated) return login();
    if (starting.current) return;
    const body = JSON.stringify({
      testId: examSet.testId,
      parts: config.mode === 'FULL' ? allParts : [...config.parts].sort((a, b) => a - b),
      durationMinutes: config.durationMinutes,
    });
    if (retryKey.current?.body !== body) retryKey.current = { body, key: newStartKey() };
    starting.current = true;
    start.mutate(retryKey.current);
  });

  function step(delta: number) {
    const minutes = Number.isFinite(durationMinutes) ? durationMinutes : 0;
    setValue('durationMinutes', clampMinutes(Math.round(minutes / 5) * 5 + delta), { shouldValidate: true });
  }

  return (
    <Card className="p-4 sm:p-6 space-y-4">
      <h3 className="text-lg font-extrabold break-words">{examSet.title}</h3>
      <Badge variant="outline">{examSet.requiredPlan}</Badge>
      <form onSubmit={submit} noValidate className="space-y-4">
        <fieldset disabled={start.isPending} className="min-w-0 space-y-4">
          <legend className="font-bold">Chế độ luyện tập</legend>
          <div className="flex flex-wrap gap-4">
            <label><input type="radio" name="mode" value="FULL" checked={mode === 'FULL'} onChange={() => {
              setValue('mode', 'FULL', { shouldValidate: true });
              setValue('durationMinutes', 120, { shouldValidate: true });
              clearErrors('parts');
            }} /> Full</label>
            <label><input type="radio" name="mode" value="PART" checked={mode === 'PART'}
              onChange={() => setValue('mode', 'PART')} /> Theo Part</label>
          </div>
          <fieldset className="grid grid-cols-2 gap-2 sm:grid-cols-4" aria-describedby="exam-parts-error">
            <legend className="font-bold mb-2">Các Part</legend>
            {examSet.parts.map(({ part, questionCount: count }) => (
              <label key={part} className="flex items-center gap-2 rounded-md border border-border p-2 text-sm">
                <input type="checkbox" checked={selectedParts.includes(part)} disabled={mode === 'FULL'}
                  onChange={(event) => setValue('parts', event.target.checked
                    ? [...parts, part] : parts.filter((value) => value !== part), { shouldValidate: true })} />
                <span>P{part} · {count} câu</span>
              </label>
            ))}
          </fieldset>
          {errors.parts && <p id="exam-parts-error" role="alert">{errors.parts.message}</p>}
          <p aria-live="polite" className="font-bold">Tổng số câu: {questionCount}</p>
          <div className="space-y-2">
            <label htmlFor="exam-duration" className="font-bold">Thời gian (phút)</label>
            <div className="flex flex-wrap gap-2">
              <Button type="button" variant="outline" size="icon" aria-label="Giảm 5 phút"
                disabled={durationMinutes <= 5} onClick={() => step(-5)}>−</Button>
              <input id="exam-duration" type="number" min="5" max="120" step="5"
                aria-invalid={Boolean(errors.durationMinutes)}
                aria-describedby="exam-duration-hint"
                className="w-20 rounded-md border border-border bg-background px-2"
                {...register('durationMinutes', { valueAsNumber: true })} />
              <Button type="button" variant="outline" size="icon" aria-label="Tăng 5 phút"
                disabled={durationMinutes >= 120} onClick={() => step(5)}>+</Button>
              <Button type="button" variant="outline" disabled={!selected.length}
                onClick={() => setValue('durationMinutes', suggested, { shouldValidate: true })}>
                Dùng thời gian gợi ý ({suggested} phút)
              </Button>
            </div>
            <p id="exam-duration-hint" className="text-sm text-ink-muted">Từ 5 đến 120 phút, theo bước 5 phút.</p>
            {errors.durationMinutes && <p role="alert">{errors.durationMinutes.message}</p>}
            {durationMinutes >= 5 && durationMinutes < listeningMinutes &&
              <p role="status">Thời gian đã chọn ngắn hơn mức gợi ý cho phần nghe ({listeningMinutes} phút).</p>}
          </div>
        </fieldset>
        {isAuthenticated && (
          <p className="text-sm text-ink-muted">
            {typeof limit === 'number' && used !== undefined
              ? `Lượt luyện thi còn lại hôm nay (ước tính): ${Math.max(0, limit - used)}/${limit}`
              : 'Chưa có thông tin số lượt luyện thi còn lại.'}
          </p>
        )}
        {start.error && <Alert type="error">{startError(start.error)}</Alert>}
        <Button type="submit" isLoading={start.isPending}>
          {!isAuthenticated ? 'Đăng nhập để bắt đầu' : start.isError ? 'Thử bắt đầu lại' : 'Bắt đầu làm bài'}
        </Button>
      </form>
    </Card>
  );
}
