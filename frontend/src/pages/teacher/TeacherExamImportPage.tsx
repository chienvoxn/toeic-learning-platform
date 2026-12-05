import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { cancelExamImport, commitExamImport, getExamImport, getExamImportPreview, uploadExamPackage } from '@/api/examImport';
import { listMyQuizzes } from '@/api/quizzes';
import { Badge, Button, Card, Input } from '@/components/atoms';
import { useAuth } from '@/features/auth/AuthContext';
import { ExamOwnerPreview } from '@/features/teacher/ExamOwnerPreview';
import { ExamValidationReport } from '@/features/teacher/ExamValidationReport';
import { examImportProblem } from '@/features/teacher/examImportMessages';
import { ForbiddenPage } from '@/pages/public/ForbiddenPage';
import type { ImportJobDetail, ImportState, OwnerPreview, ResultRef } from '@/types/examImport';
import type { OwnedQuiz } from '@/types/quiz';

const importPath = '/teacher/quizzes/import';
const maxBytes = 20 * 1024 * 1024;

const stateLabels: Record<ImportState, string> = {
  UPLOADING: 'Đang tải gói lên.',
  UPLOADED: 'Đã tải gói lên.',
  VALIDATING: 'Đang kiểm tra gói.',
  VALIDATED: 'Gói đã qua kiểm tra.',
  REJECTED: 'Gói có lỗi nội dung. Hãy sửa gói và tải lại.',
  DUPLICATE: 'Gói này đã được nhập.',
  FAILED: 'Xử lý gói thất bại. Hãy tải gói lên lại.',
  EXPIRED: 'Gói đã hết hạn. Hãy tải gói lên lại.',
  COMMITTING: 'Đang tạo bản nháp.',
  COMMITTED: 'Đã tạo bản nháp.',
  FAILED_COMMIT: 'Chưa tạo được bản nháp. Bạn có thể thử lại.',
  CANCELLED: 'Đã hủy gói nhập.',
};

type Action = 'upload' | 'reload' | 'preview' | 'commit' | 'cancel';
type Problem = ReturnType<typeof examImportProblem>;

export function TeacherExamImportPage() {
  const { user, hasPermission, logout } = useAuth();
  const { importId } = useParams();
  if (!user || !hasPermission('content:write')) return <ForbiddenPage />;
  return <ExamImportForm key={JSON.stringify([user.userId, importId])} importId={importId} logout={logout} />;
}

function ExamImportForm({ importId, logout }: { importId?: string; logout: () => void | Promise<void> }) {
  const [file, setFile] = useState<File>();
  const [fileError, setFileError] = useState('');
  const [job, setJob] = useState<ImportJobDetail>();
  const [preview, setPreview] = useState<OwnerPreview>();
  const [action, setAction] = useState<Action>();
  const [problem, setProblem] = useState<Problem>();
  const [notice, setNotice] = useState('');
  const [progress, setProgress] = useState(0);
  const pending = useRef<AbortController>();
  const status = useRef<HTMLHeadingElement>(null);
  const id = job?.importId ?? importId;

  const run = useCallback(async <T,>(kind: Action, request: (signal: AbortSignal) => Promise<T>, receive: (data: T) => void) => {
    if (pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setAction(kind);
    setProblem(undefined);
    setNotice('');
    if (kind !== 'preview') setPreview(undefined);
    try {
      const data = await request(controller.signal);
      if (!controller.signal.aborted) receive(data);
    } catch (error) {
      if (!controller.signal.aborted) {
        const nextProblem = examImportProblem(error);
        setProblem(nextProblem);
        if ('status' in nextProblem && nextProblem.status === 401) void logout();
      }
    } finally {
      if (pending.current === controller) {
        pending.current = undefined;
        setAction(undefined);
      }
    }
  }, [logout]);

  // Keep the latest auth callback without restarting the initial job read on context renders.
  const runRef = useRef(run);
  useEffect(() => { runRef.current = run; }, [run]);
  useEffect(() => {
    if (importId) void runRef.current('reload', signal => getExamImport(importId, signal), setJob);
    return () => {
      pending.current?.abort();
      pending.current = undefined;
    };
  }, [importId]);

  const state = problem?.code === 'IMPORT_EXPIRED' ? 'EXPIRED' : job?.state;
  useEffect(() => {
    if (state || problem || notice) status.current?.focus();
  }, [state, problem, notice]);

  function upload() {
    if (!file) return;
    setProgress(0);
    void run('upload', async signal => {
      const uploaded = await uploadExamPackage(file, signal, setProgress);
      if (signal.aborted || uploaded.duplicate) return uploaded;
      setJob(uploaded);
      return getExamImport(uploaded.importId, signal);
    }, setJob);
  }

  function reload() {
    if (id) void run('reload', signal => getExamImport(id, signal), setJob);
  }

  function commit() {
    if (id && job) {
      void run('commit', signal => commitExamImport(id, signal), result => {
        setJob({ ...job, state: result.state, resultRefs: result.resultRefs });
      });
    }
  }

  function cancel() {
    if (id && job) void run('cancel', signal => cancelExamImport(id, signal), () => setJob({ ...job, state: 'CANCELLED' }));
  }

  function loadPreview(selection?: { quizKey: string; page: number }) {
    if (id) void run('preview', signal => getExamImportPreview(id, signal, selection), setPreview);
  }

  function closePreview() {
    if (action === 'preview') {
      pending.current?.abort();
      pending.current = undefined;
      setAction(undefined);
    }
    setPreview(undefined);
    setNotice('Đã đóng bản xem trước.');
  }

  const canChangeJob = state === 'VALIDATED' || state === 'FAILED_COMMIT';
  const conflict = problem?.code === 'IMPORT_IN_PROGRESS' || problem?.code === 'IMPORT_STATE_INVALID';
  const showUpload = !importId && (!job || state === 'EXPIRED' || state === 'REJECTED' || state === 'CANCELLED' || state === 'FAILED');
  const blocked = problem?.code === 'IMPORT_DISABLED' || problem?.status === 401 || problem?.status === 403;
  const canShowJob = !blocked && problem?.status !== 404;
  const previousImport = problem?.alreadyCommitted;

  return (
    <Card className="space-y-5 p-5">
      <h1 className="text-2xl font-bold">Nhập gói đề thi</h1>
      {showUpload && (
        <form className="space-y-3" onSubmit={(event) => { event.preventDefault(); upload(); }}>
          <label htmlFor="exam-package" className="block font-semibold">Chọn gói đề thi (.zip)</label>
          <Input id="exam-package" type="file" accept=".zip,application/zip" disabled={!!action || blocked}
            aria-invalid={!!fileError} aria-describedby={fileError ? 'exam-package-help exam-package-error' : 'exam-package-help'}
            onChange={event => {
              const selected = event.currentTarget.files?.[0];
              const invalid = selected && (!/\.zip$/i.test(selected.name) || selected.size === 0)
                ? 'Hãy chọn tệp ZIP có nội dung.'
                : selected && selected.size > maxBytes ? 'Gói đề thi vượt quá 20 MiB.' : '';
              setFile(invalid ? undefined : selected);
              setFileError(invalid);
            }} />
          <p id="exam-package-help" className="text-sm">Tệp ZIP tối đa 20 MiB.</p>
          {fileError && <p id="exam-package-error" role="alert">{fileError}</p>}
          <Button type="submit" disabled={!file || !!action || blocked} aria-describedby={problem ? 'exam-import-problem' : undefined}>
            {problem?.retry ? 'Thử tải gói lại' : 'Tải gói lên'}
          </Button>
        </form>
      )}
      {action === 'upload' && (
        <div className="space-y-2">
          <progress aria-label="Tiến độ tải gói" value={progress} max={100} className="w-full" />
          <p>{progress}%{progress === 100 && ' · Đang kiểm tra gói'}</p>
          <Button variant="outline" onClick={() => {
            pending.current?.abort();
            pending.current = undefined;
            setAction(undefined);
            setNotice('Đã dừng tải gói lên.');
          }}>Dừng tải lên</Button>
        </div>
      )}
      <div aria-live="polite" className="space-y-3">
        <h2 ref={status} tabIndex={-1} className="font-semibold">
          {notice || (canShowJob && state && stateLabels[state]) || (action === 'reload' && 'Đang tải trạng thái gói…') || (problem && 'Không thể tiếp tục thao tác')}
        </h2>
        {action === 'commit' && <p>Đang tạo bản nháp…</p>}
        {action === 'cancel' && <p>Đang hủy gói nhập…</p>}
        {action === 'preview' && <p>Đang tải bản xem trước…</p>}
        {problem && <p id="exam-import-problem" role="alert">{problem.message}
          {problem.waitSeconds !== undefined && ` Thời gian chờ: ${problem.waitSeconds} giây.`}
        </p>}
        {canShowJob && job && (state === 'VALIDATED' || state === 'REJECTED' || state === 'FAILED_COMMIT') && <ExamValidationReport job={job} report={job.report} />}
        {canShowJob && job?.duplicate && <p>Gói này đã được nhập. <Link className="underline" to={`${importPath}/${encodeURIComponent(job.importId)}`}>Mở gói nhập trước đó</Link></p>}
        {canShowJob && job?.resultRefs && <ExamImportResults refs={job.resultRefs} />}
        {previousImport && (
          <>
            <Link className="underline" to={`${importPath}/${encodeURIComponent(previousImport.importId)}`}>Mở gói đã nhập</Link>
            <ExamImportResults refs={previousImport.resultRefs} />
          </>
        )}
      </div>
      {canShowJob && !conflict && preview && (
        <ExamOwnerPreview preview={preview} busy={!!action} onSelect={loadPreview} onClose={closePreview} />
      )}
      {!blocked && id && (
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled={!!action} onClick={reload}>Tải lại trạng thái</Button>
          {canShowJob && !preview && state === 'VALIDATED' && (
            <Button variant="outline" disabled={!!action || conflict} onClick={() => loadPreview()}>Xem trước gói</Button>
          )}
          {canShowJob && canChangeJob && (
            <Button disabled={!!action || conflict} onClick={commit} aria-describedby={problem ? 'exam-import-problem' : undefined}>
              Tạo bản nháp
            </Button>
          )}
          {canShowJob && canChangeJob && <Button variant="outline" disabled={!!action || conflict} onClick={cancel}>Hủy gói nhập</Button>}
        </div>
      )}
      {importId && <Link className="underline" to={importPath}>Chọn gói mới</Link>}
      {!importId && job && !job.duplicate && canShowJob && (
        <Link className="underline" to={`${importPath}/${encodeURIComponent(job.importId)}`}>Mở trang trạng thái gói</Link>
      )}
    </Card>
  );
}

function getImportedQuizStatusLabel(quiz: OwnedQuiz): string | null {
  if (quiz.status === 'PUBLISHED') {
    return 'Đã xuất bản';
  }
  if (quiz.provenance?.reviewRequired && !quiz.provenance?.reviewedAt) {
    return 'Chờ rà soát nguồn';
  }
  if (quiz.provenance?.reviewedAt) {
    return 'Đã rà soát';
  }
  return null;
}

function ExamImportResults({ refs }: { refs: ResultRef[] }) {
  const quizRefs = refs.filter((ref) => ref.kind === 'QUIZ');
  const hasActiveQuizRefs = quizRefs.some((ref) => ref.outputState !== 'DELETED');
  const activeQuizKey = quizRefs
    .filter((ref) => ref.outputState !== 'DELETED')
    .map((ref) => ref.id)
    .join(',');

  const [quizMap, setQuizMap] = useState<Map<string, OwnedQuiz> | null>(null);
  const [statusLoading, setStatusLoading] = useState<boolean>(hasActiveQuizRefs);
  const [statusError, setStatusError] = useState<boolean>(false);
  const [reloadSeq, setReloadSeq] = useState(0);

  useEffect(() => {
    if (!hasActiveQuizRefs) {
      setStatusLoading(false);
      setStatusError(false);
      setQuizMap(null);
      return;
    }

    const controller = new AbortController();
    setStatusLoading(true);
    setStatusError(false);

    listMyQuizzes(controller.signal)
      .then((list) => {
        if (controller.signal.aborted) return;
        if (!Array.isArray(list)) {
          setQuizMap(null);
          setStatusError(true);
          return;
        }
        const nextMap = new Map<string, OwnedQuiz>();
        for (const item of list) {
          nextMap.set(item.id, item);
        }
        setQuizMap(nextMap);
      })
      .catch(() => {
        if (controller.signal.aborted) return;
        setQuizMap(null);
        setStatusError(true);
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setStatusLoading(false);
        }
      });

    return () => {
      controller.abort();
    };
  }, [hasActiveQuizRefs, activeQuizKey, reloadSeq]);

  const handleRetryStatus = () => {
    setReloadSeq((prev) => prev + 1);
  };

  return (
    <div className="space-y-2" aria-live="polite">
      {statusLoading && (
        <p className="text-xs text-ink-muted" role="status">
          Đang tải trạng thái đề thi…
        </p>
      )}
      {!statusLoading && statusError && (
        <div className="flex flex-wrap items-center gap-2 text-xs text-destructive">
          <span>Không tải được trạng thái</span>
          <Button type="button" variant="outline" size="sm" onClick={handleRetryStatus}>
            Thử lại
          </Button>
        </div>
      )}
      <ul className="space-y-2">
        {quizRefs.map((ref) => {
          if (ref.outputState === 'DELETED') {
            return (
              <li key={ref.id}>
                {ref.title} · Đã xóa
              </li>
            );
          }

          const quiz = quizMap?.get(ref.id);
          const statusLabel = quiz ? getImportedQuizStatusLabel(quiz) : null;
          const missingFromMine = !statusLoading && !statusError && quizMap !== null && !quiz;

          return (
            <li key={ref.id} className="flex flex-wrap items-center gap-2">
              <Link to={`/teacher/quizzes/${encodeURIComponent(ref.id)}/edit`} className="underline">
                {ref.title}
              </Link>
              {statusLabel && (
                <Badge
                  variant={
                    statusLabel === 'Đã xuất bản' || statusLabel === 'Đã rà soát'
                      ? 'success'
                      : 'warning'
                  }
                  className="text-[11px]"
                >
                  {statusLabel}
                </Badge>
              )}
              {missingFromMine && (
                <>
                  <span className="text-xs text-destructive">Không tải được trạng thái</span>
                  <Button type="button" variant="outline" size="sm" onClick={handleRetryStatus}>
                    Thử lại
                  </Button>
                </>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
