
import { useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { createLesson, extractListeningErrorPayload, publishLesson, putTranscript, updateLesson } from '@/api/listening';
import { getExercises } from '@/api/listeningExercises';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Alert } from '@/components/molecules/Alert';
import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { useAuth } from '@/features/auth/AuthContext';
import { catalogActionLinkClass } from '@/features/listening/catalog/CatalogLessonCard';
import { listeningCatalogKey } from '@/features/listening/catalog/CatalogResults';
import { ExerciseEditor } from '@/features/listening/exercises/ExerciseEditor';
import { SourceBadge } from '@/features/listening/SourceBadge';
import { TranscriptEditor } from '@/features/listening/TranscriptEditor';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { resolveStudioMetadata, StudioMetadata, studioMetadataSchema } from '@/features/listening/studio/StudioMetadata';
import type { StudioMetadataValues } from '@/features/listening/studio/StudioMetadata';
import { StudioNavigationGuard } from '@/features/listening/studio/StudioNavigationGuard';
import { StudioPreview } from '@/features/listening/studio/StudioPreview';
import { StudioPublishActions } from '@/features/listening/studio/StudioPublishActions';
import { StudioQuizSelect } from '@/features/listening/studio/StudioQuizSelect';
import { StudioSource, useStudioSource } from '@/features/listening/studio/StudioSource';
import { getStudioError } from '@/features/listening/studio/studioErrors';
import { asOwnedCatalog, isReadOnly, loadStudioDocument, metadataDefaults } from '@/features/listening/studio/studioLesson';
import type { StudioDocument } from '@/features/listening/studio/studioLesson';
import type { TranscriptSegment } from '@/types/listening';
import type { ExerciseSet } from '@/types/listeningExercises';

const listPath = '/teacher/listening';
const forbiddenMessage = 'Bạn cần quyền soạn nội dung (content:write). Hãy liên hệ quản trị viên để được cấp quyền rồi đăng nhập lại.';

export function TeacherListeningEditorPage() {
  const { id } = useParams<{ id: string }>();
  return (
    <WithListeningQueryClient>
      {id ? <LoadStudio key={id} id={id} /> : <StudioEditor key="new" />}
    </WithListeningQueryClient>
  );
}

function BackLink() {
  return <Link to={listPath} className={catalogActionLinkClass}>Quay lại bài nghe</Link>;
}

function LoadStudio({ id }: { id: string }) {
  const document = useQuery({
    queryKey: ['listening', 'studio', 'document', id],
    queryFn: () => loadStudioDocument(id),
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    gcTime: 0,
  });
  if (document.isPending) return <p role="status">Đang tải bài nghe…</p>;
  if (document.isError) return (
    <div className="space-y-4">
      <Alert type="error" title="Không thể tải bài nghe">{getStudioError(document.error)}</Alert>
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="outline" onClick={() => void document.refetch()}>Thử lại</Button>
        <BackLink />
      </div>
    </div>
  );
  if (!document.data) return <MissingLesson />;
  return <StudioEditor initial={document.data} />;
}

function MissingLesson() {
  return <PageHeroBanner title="Không tìm thấy bài nghe"
    description="Bài nghe không tồn tại hoặc không thuộc tài khoản của bạn." actions={<BackLink />} />;
}

function StudioEditor({ initial }: { initial?: StudioDocument }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { hasPermission, isLoading, user } = useAuth();
  const canWrite = !isLoading && hasPermission('content:write');
  const [lesson, setLesson] = useState(initial?.lesson);
  const [missing, setMissing] = useState(false);
  const [segments, setSegments] = useState(initial?.segments ?? []);
  const currentVersion = useRef(initial?.lesson.version ?? 0);
  const form = useForm<StudioMetadataValues>({
    resolver: resolveStudioMetadata,
    defaultValues: metadataDefaults(initial?.lesson),
  });
  const source = useStudioSource(lesson?.source);
  const originalQuiz = lesson?.linkedQuiz?.quizId ?? '';
  const [quizId, setQuizId] = useState(originalQuiz);
  const [forceUnlink, setForceUnlink] = useState(false);
  const [hiddenQuiz, setHiddenQuiz] = useState(false);
  const [transcriptOpen, setTranscriptOpen] = useState(false);
  const [transcriptDirty, setTranscriptDirty] = useState(false);
  const [discardTranscript, setDiscardTranscript] = useState(false);
  const [exercisesOpened, setExercisesOpened] = useState(false);
  const [exerciseDirty, setExerciseDirty] = useState(false);
  const [latestExercises, setLatestExercises] = useState<ExerciseSet>();
  const [stale, setStale] = useState(Boolean(initial?.stale));
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const allowNavigation = useRef(false);
  const [error, setError] = useState<string>();
  const [saved, setSaved] = useState(false);

  const [previewOpen, setPreviewOpen] = useState(false);
  const [confirmPublish, setConfirmPublish] = useState(false);
  const [publishedNow, setPublishedNow] = useState(false);
  const published = lesson?.status === 'PUBLISHED';
  const quizDirty = quizId !== originalQuiz || forceUnlink;
  const { isDirty: metadataFieldsDirty, dirtyFields } = form.formState;
  const metadataDirty = metadataFieldsDirty || source.hasChanges || quizDirty;
  const dirty = metadataDirty || transcriptDirty || exerciseDirty;
  const hasSource = lesson?.source.type === 'UPLOAD'
    ? Boolean(lesson.source.media?.mediaId) : Boolean(lesson?.source.youtubeVideoId);
  const metadata = form.watch();
  const readyToPublish = Boolean(lesson?.topic && lesson.level && hasSource
    && studioMetadataSchema.safeParse(metadata).success);

  function invalidateLessons(id: string) {
    void queryClient.invalidateQueries({ queryKey: ['listening', 'lessons', 'mine', 'CATALOG', user?.userId] });
    void queryClient.invalidateQueries({ queryKey: ['listening', 'lesson', id] });
    void queryClient.invalidateQueries({ queryKey: ['listening', 'transcript', id] });
    void queryClient.invalidateQueries({ queryKey: listeningCatalogKey });
  }

  async function runWrite(action: () => Promise<void>, allowStale = false) {
    if (inFlight.current || source.isUploading || (stale && !allowStale)) return;
    inFlight.current = true;
    setBusy(true);
    setError(undefined);
    setSaved(false);
    try {
      await action();
    } catch (cause) {
      const code = extractListeningErrorPayload(cause)?.code;
      if (code === 'STALE_VERSION') setStale(true);
      else setError(getStudioError(cause));
      if (code === 'LINKED_QUIZ_INVALID') setHiddenQuiz(true);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  function applyLesson(next: NonNullable<typeof lesson>) {
    currentVersion.current = next.version;
    setLesson(next);
    setQuizId(next.linkedQuiz?.quizId ?? '');
    setForceUnlink(false);
    form.reset(metadataDefaults(next));
    source.reset(next.source.type);
  }

  function saveMetadata(values: StudioMetadataValues) {
    if (!canWrite) return;
    return runWrite(async () => {
      if (published && (!values.topic || !values.level)) {
        setError(!values.topic ? 'Vui lòng chọn chủ đề.' : 'Vui lòng chọn trình độ.');
        return;
      }

      const youtubeUrl = source.youtubeUrl.trim();
      const replacement = published ? {} : source.type === 'UPLOAD'
        ? source.mediaId ? { mediaId: source.mediaId } : {}
        : youtubeUrl ? { youtubeUrl } : {};
      if (!published && ((!lesson || source.type !== lesson.source.type) && !Object.keys(replacement).length
          || (source.type === 'UPLOAD' && source.file && !source.mediaId))) {
        setError(source.type === 'UPLOAD' ? 'Vui lòng tải video MP4 lên trước khi lưu.' : 'Vui lòng nhập liên kết video YouTube.');
        return;
      }

      const metadata = {
        title: values.title,
        description: values.description.trim() || null,
        topic: values.topic || null,
        level: values.level || null,
      };
      if (!lesson) {
        const created = await createLesson({
          ...metadata, ...replacement, scope: 'CATALOG', sourceType: source.type, rightsConfirmed: true,
        });
        source.markAttached();
        invalidateLessons(created.id);
        allowNavigation.current = true;
        navigate(`${listPath}/${created.id}/edit`, { replace: true });
        return;
      }

      const updated = await updateLesson(lesson.id, {
        ...metadata, ...replacement, version: currentVersion.current,
        ...(quizDirty ? { linkedQuizId: quizId || null } : {}),
      });
      const next = asOwnedCatalog(updated);
      if (!next) {
        setMissing(true);
        return;
      }
      if (source.mediaId) source.markAttached();
      setHiddenQuiz(!quizDirty && Boolean(originalQuiz || hiddenQuiz) && !next.linkedQuiz);
      if (Object.keys(replacement).length) setPreviewOpen(false);
      applyLesson(next);
      invalidateLessons(next.id);
      setSaved(true);
    });
  }

  function closeTranscript() {
    setTranscriptOpen(false);
    setTranscriptDirty(false);
    setDiscardTranscript(false);
  }

  function saveTranscript(nextSegments: TranscriptSegment[]) {
    if (!lesson || !canWrite) return Promise.resolve();
    return runWrite(async () => {
      const next = await putTranscript(lesson.id, { version: currentVersion.current, segments: nextSegments });
      currentVersion.current = next.version;
      setSegments(next.segments);
      setLesson({ ...lesson, version: next.version, transcript: {
        available: next.segments.length > 0, segmentCount: next.segments.length,
      } });
      closeTranscript();
      invalidateLessons(lesson.id);
      setSaved(true);
    });
  }

  function publish() {
    if (!lesson || lesson.status !== 'DRAFT' || !canWrite || dirty || !readyToPublish) return;
    setConfirmPublish(false);
    setPreviewOpen(false);
    return runWrite(async () => {
      const next = await publishLesson(lesson.id, currentVersion.current);
      applyLesson(next);
      invalidateLessons(next.id);
      setPublishedNow(true);
    });
  }

  async function reloadLatest() {
    if (!lesson) return;
    await runWrite(async () => {
      const next = await loadStudioDocument(lesson.id);
      if (!next) {
        setMissing(true);
        return;
      }
      if (next.stale) {
        setStale(true);
        return;
      }
      if (exercisesOpened && next.lesson.status !== 'TAKEN_DOWN') {
        const exercises = await getExercises(lesson.id);
        if (exercises.version !== next.lesson.version) {
          setStale(true);
          return;
        }
        setLatestExercises(exercises);
      }
      setHiddenQuiz(Boolean(hiddenQuiz || originalQuiz) && !next.lesson.linkedQuiz);
      setPreviewOpen(false);
      if (exercisesOpened) {
        currentVersion.current = next.lesson.version;
        setLesson(next.lesson);
        form.reset(metadataDefaults(next.lesson), { keepDirtyValues: Object.keys(dirtyFields).length > 0 });
        if (!quizDirty) setQuizId(next.lesson.linkedQuiz?.quizId ?? '');
        if (!source.hasChanges) source.reset(next.lesson.source.type);
      } else {
        applyLesson(next.lesson);
      }
      setSegments(next.segments);
      if (!exercisesOpened || !transcriptDirty) closeTranscript();
      setStale(false);
    }, true);
  }

  if (missing) return <MissingLesson />;
  const staleAlert = stale && <Alert type="warning" title="Bài đã được cập nhật ở nơi khác">
    <Button type="button" variant="outline" size="sm" disabled={busy || source.isUploading}
      onClick={() => void reloadLatest()}>Tải lại bản mới nhất</Button>
  </Alert>;
  const exercisesCard = lesson?.scope === 'CATALOG' && canWrite && lesson.status !== 'TAKEN_DOWN' && (
    <Card variant="elevated">
      <CardHeader><CardTitle>Bài tập</CardTitle></CardHeader>
      <CardContent>
        <ExerciseEditor lessonId={lesson.id} version={currentVersion.current}
          latest={latestExercises} readOnly={isReadOnly(lesson)} disabled={busy || source.isUploading}
          stale={stale} runWrite={(action) => runWrite(() => action(currentVersion.current))}
          onOpen={() => setExercisesOpened(true)} onDirtyChange={setExerciseDirty} onStale={() => setStale(true)}
          onVersionChange={(next) => {
            currentVersion.current = next;
            setLesson((previous) => previous && { ...previous, version: next });
            invalidateLessons(lesson.id);
          }} />
      </CardContent>
    </Card>
  );
  if (lesson && isReadOnly(lesson)) {
    return <div className="space-y-6">
      <PageHeroBanner title={lesson.title} description={lesson.status === 'TAKEN_DOWN'
        ? 'Bài đang bị quản trị viên gỡ' : 'Bài nghe đã được lưu trữ'} actions={<BackLink />} />
      {staleAlert}
      {error && <Alert type="error" title="Không thể hoàn tất thao tác">{error}</Alert>}
      {exercisesCard}
    </div>;
  }

  const formDisabled = busy || !canWrite;
  return (
    <div className="space-y-6">
      <StudioNavigationGuard dirty={dirty} allowNavigation={allowNavigation} />
      <PageHeroBanner title={lesson ? 'Chỉnh sửa bài nghe' : 'Soạn bài nghe mới'}
        description={lesson ? lesson.title : 'Tạo bản nháp cho thư viện bài nghe.'} actions={<BackLink />} />

      {!isLoading && !canWrite && <Alert type="warning" title="Thiếu quyền soạn bài">{forbiddenMessage}</Alert>}
      {staleAlert}
      {error && <Alert type="error" title="Không thể hoàn tất thao tác">{error}</Alert>}
      {saved && <p role="status" className="text-sm font-bold">Đã lưu thay đổi.</p>}

      <Card variant="elevated">
        <CardHeader><CardTitle>Thông tin và nguồn video</CardTitle></CardHeader>
        <CardContent>
          <form noValidate onSubmit={form.handleSubmit(saveMetadata)} className="space-y-5">
            <fieldset disabled={formDisabled || source.isUploading} className="space-y-5">
              <StudioMetadata form={form} isPublished={published} />
              {lesson && <StudioQuizSelect linkedQuiz={lesson.linkedQuiz} value={quizId} hiddenLink={hiddenQuiz}
                onChange={(next) => {
                  setQuizId(next);
                  setForceUnlink(next === '' && hiddenQuiz);
                }} />}
            </fieldset>
            {published ? <div className="space-y-2">
              <SourceBadge sourceType={lesson.source.type} />
              <p className="text-sm text-ink-muted">Không thể đổi video của bài đã xuất bản; hãy lưu trữ rồi tạo bài mới</p>
            </div> : <StudioSource source={source} existing={lesson?.source} disabled={formDisabled} />}
            <Button type="submit" disabled={formDisabled || stale || source.isUploading}>
              {lesson ? 'Lưu thông tin' : 'Lưu nháp'}
            </Button>
          </form>
        </CardContent>
      </Card>

      {lesson && <Card variant="elevated">
        <CardHeader><CardTitle>Bản chép lời</CardTitle></CardHeader>
        <CardContent className="space-y-4">
          {transcriptOpen ? <fieldset disabled={formDisabled || source.isUploading}
            onChange={() => setTranscriptDirty(true)}>
            <TranscriptEditor initialSegments={segments} version={lesson.version}
              isSaving={busy || source.isUploading || stale} onSave={saveTranscript}
              onReloadLatest={async () => { await reloadLatest(); return currentVersion.current; }}
              onCancel={() => transcriptDirty ? setDiscardTranscript(true) : closeTranscript()} />
          </fieldset> : <>
            <p className="text-sm text-ink-muted">{segments.length ? `${segments.length} đoạn` : 'Chưa có bản chép lời.'}</p>
            <Button type="button" variant="outline" disabled={formDisabled || source.isUploading || stale}
              onClick={() => setTranscriptOpen(true)}>Chỉnh sửa bản chép lời</Button>
          </>}
        </CardContent>
      </Card>}
      {exercisesCard}
      {lesson && <StudioPublishActions title={lesson.title} draft={!published} dirty={dirty}
        ready={readyToPublish} disabled={busy || source.isUploading || stale || !canWrite}
        busy={busy} published={publishedNow} confirmOpen={confirmPublish}
        onPreview={() => setPreviewOpen(true)} onOpenConfirm={() => setConfirmPublish(true)}
        onCloseConfirm={() => setConfirmPublish(false)} onPublish={() => void publish()} />}
      {lesson && previewOpen && (
        <StudioPreview lesson={lesson} segments={segments} onClose={() => setPreviewOpen(false)} />
      )}
      <ConfirmDialog isOpen={discardTranscript} onClose={() => setDiscardTranscript(false)}
        onConfirm={closeTranscript} title="Bỏ thay đổi bản chép lời?"
        description="Bản chép lời sẽ trở về nội dung đã lưu." confirmText="Bỏ thay đổi" variant="destructive" />
    </div>
  );
}
