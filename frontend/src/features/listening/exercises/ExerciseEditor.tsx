import { useEffect, useId, useRef, useState } from 'react';
import { useFieldArray, useForm } from 'react-hook-form';
import { extractExerciseError, getExercises, putExercises } from '@/api/listeningExercises';
import { Button } from '@/components/atoms/Button';
import { Alert } from '@/components/molecules/Alert';
import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';
import type { ExerciseSet, ExerciseQuestionInput } from '@/types/listeningExercises';
import { ExercisePreview } from './ExercisePreview';
import { QuestionForm } from './QuestionForm';
import {
  emptyExerciseDraft, exerciseChoices, maxExerciseQuestions, resolveExerciseForm, toExerciseDrafts, toExerciseInputs,
} from './exerciseDraft';
import type { ExerciseFormValues } from './exerciseDraft';

type QuestionField = Exclude<keyof ExerciseFormValues['questions'][number], 'options'> | `options.${typeof exerciseChoices[number]}`;

const questionFields: QuestionField[] = [
  'prompt', 'correctChoice', 'explanation', 'startMs', 'endMs', ...exerciseChoices.map((key) => `options.${key}` as const),
];

interface Props {
  lessonId: string;
  version: number;
  latest?: ExerciseSet;
  readOnly: boolean;
  disabled: boolean;
  stale: boolean;
  runWrite: (action: (version: number) => Promise<void>) => Promise<void>;
  onOpen: () => void;
  onDirtyChange: (dirty: boolean) => void;
  onStale: () => void;
  onVersionChange: (next: number) => void;
}

export function ExerciseEditor({
  lessonId, version, latest, readOnly, disabled, stale, runWrite, onOpen, onDirtyChange, onStale, onVersionChange,
}: Props) {
  const id = useId();
  const [snapshot, setSnapshot] = useState(latest);
  const appliedLatest = useRef(latest);
  const [loading, setLoading] = useState(false);
  const [notification, setNotification] = useState<string>();
  const [problem, setProblem] = useState<string>();
  const [invalidState, setInvalidState] = useState(false);
  const [confirmation, setConfirmation] = useState<'empty' | 'discard'>();
  const {
    control, register, watch, getValues, reset, clearErrors, setError, handleSubmit, formState: { isDirty, errors },
  } = useForm<ExerciseFormValues>({
    defaultValues: { questions: toExerciseDrafts(latest?.questions ?? []) },
    resolver: resolveExerciseForm,
  });
  const { fields, append, move, remove } = useFieldArray({ control, name: 'questions' });
  const questions = watch('questions');
  const isReadOnly = readOnly || invalidState;

  useEffect(() => {
    onDirtyChange(isDirty);
  }, [isDirty, onDirtyChange]);

  useEffect(() => {
    if (!latest || appliedLatest.current === latest) return;
    appliedLatest.current = latest;
    const draft = isDirty ? getValues() : undefined;
    setSnapshot(latest);
    setProblem(undefined);
    setInvalidState(false);
    reset({ questions: toExerciseDrafts(latest.questions) });
    if (draft) reset(draft, { keepDefaultValues: true });
    setNotification(draft
      ? 'Đã tải phiên bản mới. Bản nháp vẫn được giữ. Chọn Hủy thay đổi bài tập để xem bộ câu hỏi đã lưu.'
      : 'Đã tải bộ câu hỏi mới nhất.');
  }, [getValues, isDirty, latest, reset]);

  function showError(cause: unknown, questionCount: number) {
    const { code, status, field } = extractExerciseError(cause);
    if (code === 'STALE_VERSION') {
      onStale();
    } else if (code === 'INVALID_STATE') {
      setInvalidState(true);
      setProblem('Bài nghe đã được lưu trữ hoặc bị gỡ. Bộ câu hỏi chỉ có thể xem.');
    } else if (status === 403) {
      setSnapshot(undefined);
      setProblem('Bạn cần quyền soạn nội dung (content:write) để mở bộ câu hỏi.');
    } else if (status === 404) {
      setSnapshot(undefined);
      setProblem('Bài nghe không còn khả dụng.');
    } else if (status === 413) {
      setProblem('Bộ câu hỏi quá lớn');
    } else if (status === 400) {
      const paths = field === 'options' ? questionFields.filter((path) => path.startsWith('options.'))
        : questionFields.filter((path) => path === field);
      if (questionCount && paths.length) {
        // Content reports a field name without a question index.
        const message = field === 'options' ? 'Máy chủ yêu cầu các lựa chọn hợp lệ và khác nhau.'
          : 'Máy chủ báo trường này không hợp lệ.';
        for (let index = 0; index < questionCount; index++) {
          for (const path of paths) setError(`questions.${index}.${path}`, { type: 'server', message });
        }
      } else {
        setProblem(field === 'scope' ? 'Chỉ bài thư viện mới có bài tập.'
          : 'Máy chủ không chấp nhận bộ câu hỏi. Vui lòng kiểm tra rồi thử lại.');
      }
    } else {
      setProblem('Không thể hoàn tất thao tác với bộ câu hỏi. Vui lòng thử lại.');
    }
  }

  function open() {
    void runWrite(async (currentVersion) => {
      onOpen();
      setProblem(undefined);
      setLoading(true);
      try {
        const result = await getExercises(lessonId);
        setSnapshot(result);
        reset({ questions: toExerciseDrafts(result.questions) });
        if (result.version !== currentVersion) onStale();
      } catch (cause) {
        showError(cause, 0);
      } finally {
        setLoading(false);
      }
    });
  }

  function save(inputs: ExerciseQuestionInput[]) {
    if (disabled || stale || isReadOnly || !snapshot) return;
    void runWrite(async (currentVersion) => {
      setConfirmation(undefined);
      setProblem(undefined);
      setNotification(undefined);
      clearErrors();
      try {
        const result = await putExercises(lessonId, { version: currentVersion, questions: inputs });
        setSnapshot(result);
        reset({ questions: toExerciseDrafts(result.questions) });
        onVersionChange(result.version);
        setNotification('Đã lưu bài tập.');
      } catch (cause) {
        showError(cause, inputs.length);
      }
    });
  }

  function discard() {
    reset({ questions: toExerciseDrafts(snapshot?.questions ?? []) });
    setConfirmation(undefined);
    setProblem(undefined);
    setNotification(undefined);
  }

  return (
    <div className="space-y-4">
      {problem && <Alert type="error" title="Không thể hoàn tất thao tác với bài tập">{problem}</Alert>}
      {notification && <p className="text-sm font-bold" role="status">{notification}</p>}
      {loading && <p role="status">Đang tải bộ câu hỏi…</p>}
      {!snapshot && !loading && <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" disabled={disabled || stale} onClick={open}>
          {problem ? 'Thử tải lại bài tập' : 'Mở bài tập'}
        </Button>
        {isDirty && <Button type="button" variant="outline" disabled={disabled}
          onClick={() => setConfirmation('discard')}>Hủy thay đổi bài tập</Button>}
      </div>}
      {snapshot && !loading && (
        <form noValidate aria-label="Soạn bộ câu hỏi" onSubmit={handleSubmit(({ questions: draft }) => {
          if (disabled || stale || isReadOnly || !isDirty) return;
          if (!draft.length) setConfirmation('empty');
          else save(toExerciseInputs(draft));
        })} className="space-y-4">
          <div id={id} className="text-sm text-ink-muted">
            {fields.length ? `${fields.length}/${maxExerciseQuestions} câu hỏi` : 'Chưa có câu hỏi.'}
            {readOnly && ' Bài tập chỉ có thể xem.'}
          </div>
          <fieldset disabled={disabled || isReadOnly} aria-describedby={id} className="min-w-0 space-y-4">
            {fields.map((field, index) => (
              <QuestionForm key={field.id} index={index} count={fields.length} register={register}
                errors={errors.questions?.[index]} hasFourthOption={Boolean(questions[index]?.options.D.trim())}
                readOnly={isReadOnly} onMove={move} onRemove={remove} />
            ))}
            {!isReadOnly && <Button type="button" variant="outline" disabled={fields.length >= maxExerciseQuestions}
              onClick={() => append(emptyExerciseDraft(), { focusName: `questions.${fields.length}.prompt` })}>
              Thêm câu hỏi
            </Button>}
            {errors.questions?.root?.message && <p role="alert">{errors.questions.root.message}</p>}
          </fieldset>
          <div className="flex flex-wrap gap-2">
            <ExercisePreview questions={questions} disabled={disabled || !fields.length} />
            {!isReadOnly && <>
              <Button type="button" variant="outline" disabled={disabled || !isDirty}
                onClick={() => setConfirmation('discard')}>Hủy thay đổi bài tập</Button>
              <Button type="submit" disabled={disabled || stale || !isDirty || snapshot.version > version}>Lưu bài tập</Button>
            </>}
          </div>
        </form>
      )}
      <ConfirmDialog isOpen={Boolean(confirmation)} onClose={() => setConfirmation(undefined)}
        onConfirm={() => confirmation === 'empty' ? save([]) : discard()}
        title={confirmation === 'empty' ? 'Xóa toàn bộ câu hỏi?' : 'Bỏ thay đổi bài tập?'}
        description={confirmation === 'empty' ? 'Thao tác lưu sẽ xóa toàn bộ câu hỏi đã lưu của bài nghe.'
          : 'Bộ câu hỏi sẽ trở về nội dung đã lưu.'}
        confirmText={confirmation === 'empty' ? 'Xóa và lưu' : 'Bỏ thay đổi bài tập'} variant="destructive" />
    </div>
  );
}
