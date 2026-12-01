import { useId } from 'react';
import type { FieldErrors, UseFormRegister } from 'react-hook-form';
import { Button } from '@/components/atoms/Button';
import { exerciseChoices } from './exerciseDraft';
import type { ExerciseFormValues } from './exerciseDraft';

type QuestionFields = ExerciseFormValues['questions'][number];
type QuestionField = Exclude<keyof QuestionFields, 'options'> | `options.${keyof QuestionFields['options']}`;

interface Props {
  index: number;
  count: number;
  register: UseFormRegister<ExerciseFormValues>;
  errors?: FieldErrors<QuestionFields>;
  hasFourthOption: boolean;
  readOnly: boolean;
  onMove: (from: number, to: number) => void;
  onRemove: (index: number) => void;
}

const fieldClass = 'w-full min-w-0 rounded-md border border-border bg-surface px-3 py-2 text-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';

export function QuestionForm({ index, count, register, errors, hasFourthOption, readOnly, onMove, onRemove }: Props) {
  const id = useId();
  const number = index + 1;

  function field(name: QuestionField, label: string, message?: string, kind: 'text' | 'textarea' | 'time' | 'choice' = 'text') {
    const inputId = `${id}-${name}`;
    const attrs = {
      ...register(`questions.${index}.${name}`),
      id: inputId,
      className: fieldClass,
      required: name === 'prompt' || name === 'correctChoice' || /^options\.[ABC]$/.test(name),
      'aria-invalid': message ? true : undefined,
      'aria-describedby': message ? `${inputId}-error` : undefined,
    };
    return (
      <div key={name} className="min-w-0 space-y-1">
        <label className="block text-sm font-bold" htmlFor={inputId}>{label}</label>
        {kind === 'textarea' ? <textarea {...attrs} rows={2} /> : kind === 'choice' ? (
          <select {...attrs}>
            <option value="">Chọn đáp án</option>
            {exerciseChoices.map((choice) => (
              <option key={choice} value={choice} disabled={choice === 'D' && !hasFourthOption}>{choice}</option>
            ))}
          </select>
        ) : <input {...attrs} type="text" inputMode={kind === 'time' ? 'numeric' : undefined} />}
        {message && <p id={`${inputId}-error`} role="alert" className="text-sm text-destructive">{message}</p>}
      </div>
    );
  }

  return (
    <fieldset className="min-w-0 space-y-4 rounded-md border border-border p-3 sm:p-4">
      <legend className="px-1 text-sm font-extrabold">Câu {number}</legend>
      {!readOnly && <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" size="sm" aria-label={`Đưa câu ${number} lên`}
          disabled={index === 0} onClick={() => onMove(index, index - 1)}>Lên</Button>
        <Button type="button" variant="outline" size="sm" aria-label={`Đưa câu ${number} xuống`}
          disabled={number === count} onClick={() => onMove(index, index + 1)}>Xuống</Button>
        <Button type="button" variant="ghost" size="sm" aria-label={`Xóa câu ${number}`}
          onClick={() => onRemove(index)}>Xóa</Button>
      </div>}
      {field('prompt', 'Câu hỏi', errors?.prompt?.message, 'textarea')}
      <div className="grid gap-3 sm:grid-cols-2">
        {exerciseChoices.map((choice) => field(`options.${choice}`, `Lựa chọn ${choice}${choice === 'D' ? ' (tùy chọn)' : ''}`,
          errors?.options?.[choice]?.message))}
      </div>
      {field('correctChoice', 'Đáp án đúng', errors?.correctChoice?.message, 'choice')}
      {field('explanation', 'Giải thích (tùy chọn)', errors?.explanation?.message, 'textarea')}
      <div className="grid gap-3 sm:grid-cols-2">
        {field('startMs', 'Bắt đầu (ms, tùy chọn)', errors?.startMs?.message, 'time')}
        {field('endMs', 'Kết thúc (ms, tùy chọn)', errors?.endMs?.message, 'time')}
      </div>
    </fieldset>
  );
}
