import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import * as Tabs from '@radix-ui/react-tabs';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Film, Youtube } from 'lucide-react';
import { z } from 'zod';
import {
  createLesson,
  deleteMedia,
  getMedia,
  getQuota,
} from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Input } from '@/components/atoms/Input';
import { Select } from '@/components/atoms/Select';
import { Alert } from '@/components/molecules/Alert';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { useAuth } from '@/features/auth/AuthContext';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { LEVEL_LABELS, TOPIC_LABELS } from '@/features/listening/format';
import { QuotaCard } from '@/features/listening/QuotaCard';
import { UploadDropzone } from '@/features/listening/UploadDropzone';
import { isAbortError, uploadVideo } from '@/lib/upload';

const mp4LessonSchema = z.object({
  title: z
    .string()
    .trim()
    .min(1, 'Vui lòng nhập tiêu đề bài nghe.')
    .max(160, 'Tiêu đề tối đa 160 ký tự.'),
  description: z
    .string()
    .max(2000, 'Mô tả tối đa 2.000 ký tự.')
    .optional(),
  topic: z.string().optional(),
  level: z.string().optional(),
  runPreflight: z.boolean(),
  rightsConfirmed: z.boolean().refine((val) => val === true, {
    message: 'Bạn bắt buộc phải xác nhận quyền sử dụng nội dung trước khi tạo bài nghe.',
  }),
});

type Mp4LessonFormValues = z.infer<typeof mp4LessonSchema>;

const youtubeLessonSchema = z.object({
  youtubeUrl: z
    .string()
    .trim()
    .min(1, 'Vui lòng nhập liên kết video YouTube.')
    .refine((value) => /^https:\/\//i.test(value), {
      message: 'Liên kết YouTube phải bắt đầu bằng https://.',
    }),
  title: z
    .string()
    .trim()
    .min(1, 'Vui lòng nhập tiêu đề bài nghe.')
    .max(160, 'Tiêu đề tối đa 160 ký tự.'),
  description: z
    .string()
    .max(2000, 'Mô tả tối đa 2.000 ký tự.')
    .optional(),
  topic: z.string().optional(),
  level: z.string().optional(),
  rightsConfirmed: z.boolean().refine((val) => val === true, {
    message: 'Bạn bắt buộc phải xác nhận quyền sử dụng nội dung trước khi tạo bài nghe.',
  }),
});

type YoutubeLessonFormValues = z.infer<typeof youtubeLessonSchema>;

const TOPIC_OPTIONS = [
  { value: '', label: 'Không chọn chủ đề' },
  ...Object.entries(TOPIC_LABELS).map(([value, label]) => ({ value, label })),
];

const LEVEL_OPTIONS = [
  { value: '', label: 'Không chọn trình độ' },
  ...Object.entries(LEVEL_LABELS).map(([value, label]) => ({ value, label })),
];

export function ListeningNewPage() {
  return (
    <WithListeningQueryClient>
      <ListeningNewPageContent />
    </WithListeningQueryClient>
  );
}

function ListeningNewPageContent() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { hasPermission, isLoading: authLoading } = useAuth();

  const canWriteListening =
    hasPermission('listening:private:write') || hasPermission('content:write');

  const [activeTab, setActiveTab] = useState<'UPLOAD' | 'YOUTUBE'>('UPLOAD');
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const [isUploading, setIsUploading] = useState(false);
  const [progressPercent, setProgressPercent] = useState(0);
  const [loadedBytes, setLoadedBytes] = useState(0);
  const [totalBytes, setTotalBytes] = useState(0);
  const [preflightWarning, setPreflightWarning] = useState<string | null>(null);
  const [uploadWarnings, setUploadWarnings] = useState<string[]>([]);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const [readyMediaId, setReadyMediaId] = useState<string | null>(null);
  const [reservedMediaId, setReservedMediaId] = useState<string | null>(null);
  const [mp4SubmitError, setMp4SubmitError] = useState<string | null>(null);
  const [isCreatingMp4Lesson, setIsCreatingMp4Lesson] = useState(false);

  const [youtubeSubmitError, setYoutubeSubmitError] = useState<string | null>(null);
  const [isCreatingYoutubeLesson, setIsCreatingYoutubeLesson] = useState(false);

  const uploadAbortRef = useRef<AbortController | null>(null);

  const quotaQuery = useQuery({
    queryKey: ['listening', 'quota'],
    queryFn: () => getQuota(),
  });

  const mp4Form = useForm<Mp4LessonFormValues>({
    resolver: zodResolver(mp4LessonSchema),
    defaultValues: {
      title: '',
      description: '',
      topic: '',
      level: '',
      runPreflight: true,
      rightsConfirmed: false,
    },
  });

  const youtubeForm = useForm<YoutubeLessonFormValues>({
    resolver: zodResolver(youtubeLessonSchema),
    defaultValues: {
      youtubeUrl: '',
      title: '',
      description: '',
      topic: '',
      level: '',
      rightsConfirmed: false,
    },
  });

  useEffect(() => {
    return () => {
      uploadAbortRef.current?.abort();
    };
  }, []);

  const cleanupUnattachedMedia = (mediaId: string | null) => {
    if (!mediaId) return;
    void deleteMedia(mediaId).catch(() => undefined);
  };

  const handleSelectFile = (nextFile: File | null) => {
    if (readyMediaId) {
      cleanupUnattachedMedia(readyMediaId);
      setReadyMediaId(null);
    }
    if (reservedMediaId) {
      cleanupUnattachedMedia(reservedMediaId);
      setReservedMediaId(null);
    }
    setSelectedFile(nextFile);
    setFileError(null);
    setUploadError(null);
    setMp4SubmitError(null);
    setPreflightWarning(null);
    setUploadWarnings([]);
    setProgressPercent(0);
    setLoadedBytes(0);
    setTotalBytes(nextFile?.size ?? 0);

    if (nextFile && !mp4Form.getValues('title').trim()) {
      const baseName = nextFile.name.replace(/\.mp4$/i, '').trim();
      if (baseName) {
        mp4Form.setValue('title', baseName.slice(0, 160), { shouldValidate: false });
      }
    }
  };

  const handleCancelUpload = () => {
    uploadAbortRef.current?.abort();
  };

  const runMp4UploadAndCreate = async (values: Mp4LessonFormValues) => {
    if (!selectedFile && !readyMediaId) {
      setFileError('Vui lòng chọn tệp video MP4 trước khi tiếp tục.');
      return;
    }

    setFileError(null);
    setUploadError(null);
    setMp4SubmitError(null);

    let mediaId = readyMediaId;

    if (!mediaId && selectedFile) {
      // If a previous attempt reserved a mediaId, reconcile its status first
      if (reservedMediaId) {
        try {
          const existing = await getMedia(reservedMediaId);
          if (existing.status === 'READY') {
            mediaId = existing.mediaId;
            setReadyMediaId(existing.mediaId);
          } else if (existing.status === 'RESERVED' || existing.status === 'UPLOADING') {
            await deleteMedia(reservedMediaId).catch(() => undefined);
            setReservedMediaId(null);
          }
        } catch {
          setReservedMediaId(null);
        }
      }
    }

    if (!mediaId && selectedFile) {
      const controller = new AbortController();
      uploadAbortRef.current = controller;
      setIsUploading(true);
      setProgressPercent(0);
      setLoadedBytes(0);
      setTotalBytes(selectedFile.size);
      setPreflightWarning(null);
      setUploadWarnings([]);

      try {
        const result = await uploadVideo(selectedFile, {
          maxFileBytes: quotaQuery.data?.limits.maxFileBytes,
          runPreflight: values.runPreflight,
          signal: controller.signal,
          onPreflight: (preflight) => {
            if (!preflight.playable) {
              setPreflightWarning(
                'Trình duyệt có thể không phát được tệp MP4 này (codec hoặc cấu trúc chưa tương thích). Hệ thống vẫn cho phép tiếp tục tải lên.'
              );
            }
          },
          onReserved: (reservation) => {
            setReservedMediaId(reservation.mediaId);
          },
          onProgress: (progress) => {
            setProgressPercent(progress.percent);
            setLoadedBytes(progress.loaded);
            setTotalBytes(progress.total);
          },
        });

        mediaId = result.mediaId;
        setReadyMediaId(result.mediaId);
        setReservedMediaId(null);
        setProgressPercent(100);
        setUploadWarnings(result.warnings);
      } catch (error) {
        if (isAbortError(error)) {
          setReservedMediaId(null);
          setProgressPercent(0);
          setLoadedBytes(0);
          setUploadError('Đã hủy tải lên và hoàn trả hạn mức.');
        } else {
          setUploadError(getListeningErrorMessage(error));
        }
        return;
      } finally {
        setIsUploading(false);
        if (uploadAbortRef.current === controller) {
          uploadAbortRef.current = null;
        }
      }
    }

    if (!mediaId) {
      return;
    }

    setIsCreatingMp4Lesson(true);
    try {
      const created = await createLesson({
        scope: 'PRIVATE',
        title: values.title.trim(),
        description: values.description?.trim() ? values.description.trim() : null,
        topic: values.topic || null,
        level: values.level || null,
        sourceType: 'UPLOAD',
        mediaId,
        rightsConfirmed: true,
      });

      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['listening', 'lessons'] }),
        queryClient.invalidateQueries({ queryKey: ['listening', 'quota'] }),
      ]);
      navigate(`/learner/listening/${created.id}`);
    } catch (error) {
      setMp4SubmitError(getListeningErrorMessage(error));
    } finally {
      setIsCreatingMp4Lesson(false);
    }
  };

  const handleRetryMp4 = () => {
    void mp4Form.handleSubmit(runMp4UploadAndCreate)();
  };

  const onSubmitYoutube = async (values: YoutubeLessonFormValues) => {
    setYoutubeSubmitError(null);
    setIsCreatingYoutubeLesson(true);
    try {
      const created = await createLesson({
        scope: 'PRIVATE',
        title: values.title.trim(),
        description: values.description?.trim() ? values.description.trim() : null,
        topic: values.topic || null,
        level: values.level || null,
        sourceType: 'YOUTUBE',
        youtubeUrl: values.youtubeUrl.trim(),
        rightsConfirmed: true,
      });

      await queryClient.invalidateQueries({ queryKey: ['listening', 'lessons'] });
      navigate(`/learner/listening/${created.id}`);
    } catch (error) {
      setYoutubeSubmitError(getListeningErrorMessage(error));
    } finally {
      setIsCreatingYoutubeLesson(false);
    }
  };

  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title="Thêm bài luyện nghe mới"
        description="Tải lên tệp video MP4 cá nhân hoặc thêm liên kết YouTube chính thức để luyện nghe và ghi chú."
        actions={
          <Link
            to="/learner/listening"
            className="inline-flex items-center justify-center gap-2 h-10 px-4 rounded-md border border-border bg-surface text-sm font-bold text-foreground hover:bg-muted transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            Quay lại thư viện
          </Link>
        }
      />

      {!authLoading && !canWriteListening && (
        <Alert type="warning" title="Thiếu quyền tạo bài luyện nghe">
          Tài khoản hiện tại chưa có quyền <code className="font-mono font-bold">listening:private:write</code> trong token đăng nhập. Vui lòng{' '}
          <strong className="font-extrabold">ĐĂNG NHẬP LẠI</strong> để nhận quyền mới trước khi tải lên hoặc tạo bài.
        </Alert>
      )}

      <QuotaCard
        quota={quotaQuery.data}
        isLoading={quotaQuery.isLoading}
        isError={quotaQuery.isError}
        errorMessage={quotaQuery.error ? getListeningErrorMessage(quotaQuery.error) : undefined}
        onRetry={() => void quotaQuery.refetch()}
      />

      <Card variant="elevated">
        <Tabs.Root
          value={activeTab}
          onValueChange={(value) => {
            if (isUploading || isCreatingMp4Lesson || isCreatingYoutubeLesson) return;
            setActiveTab(value as 'UPLOAD' | 'YOUTUBE');
          }}
        >
          <CardHeader className="pb-4 border-b border-border/30">
            <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
              <CardTitle>Chọn nguồn video</CardTitle>
              <Tabs.List
                className="inline-flex rounded-md border border-border bg-muted p-1 gap-1"
                aria-label="Nguồn video luyện nghe"
              >
                <Tabs.Trigger
                  value="UPLOAD"
                  className="inline-flex items-center gap-2 rounded-sm px-3.5 py-2 text-sm font-bold text-foreground transition-colors data-[state=active]:bg-primary data-[state=active]:text-primary-foreground data-[state=active]:border data-[state=active]:border-border data-[state=active]:shadow-subtle focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  <Film className="h-4 w-4" aria-hidden="true" />
                  Tải MP4
                </Tabs.Trigger>
                <Tabs.Trigger
                  value="YOUTUBE"
                  className="inline-flex items-center gap-2 rounded-sm px-3.5 py-2 text-sm font-bold text-foreground transition-colors data-[state=active]:bg-primary data-[state=active]:text-primary-foreground data-[state=active]:border data-[state=active]:border-border data-[state=active]:shadow-subtle focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                  <Youtube className="h-4 w-4" aria-hidden="true" />
                  Link YouTube
                </Tabs.Trigger>
              </Tabs.List>
            </div>
          </CardHeader>

          <CardContent className="pt-6">
            <Tabs.Content value="UPLOAD" className="focus-visible:outline-none">
              <form
                onSubmit={mp4Form.handleSubmit(runMp4UploadAndCreate)}
                className="space-y-5"
                noValidate
              >
                <UploadDropzone
                  selectedFile={selectedFile}
                  maxFileBytes={quotaQuery.data?.limits.maxFileBytes}
                  isUploading={isUploading}
                  progressPercent={progressPercent}
                  loadedBytes={loadedBytes}
                  totalBytes={totalBytes}
                  uploadError={uploadError}
                  preflightWarning={preflightWarning}
                  canRetry={Boolean(selectedFile) && !isUploading}
                  uploadedReady={Boolean(readyMediaId)}
                  onSelectFile={handleSelectFile}
                  onCancelUpload={handleCancelUpload}
                  onRetryUpload={handleRetryMp4}
                />

                {fileError && (
                  <Alert type="error" title="Chưa chọn tệp">
                    {fileError}
                  </Alert>
                )}

                {uploadWarnings.includes('NOT_FASTSTART') && (
                  <Alert type="info" title="Lưu ý tối ưu tua video">
                    Tệp MP4 đã tải lên thành công nhưng hộp siêu dữ liệu (moov) nằm sau dữ liệu video (chưa bật faststart), nên lần tua đầu tiên có thể mất thêm vài giây tải.
                  </Alert>
                )}

                <label className="flex items-start gap-2.5 text-sm text-foreground cursor-pointer">
                  <input
                    type="checkbox"
                    className="mt-1 h-4 w-4 rounded-sm border-border"
                    disabled={isUploading || isCreatingMp4Lesson}
                    {...mp4Form.register('runPreflight')}
                  />
                  <span>
                    Kiểm tra khả năng phát trên trình duyệt trước khi tải lên (chỉ cảnh báo, không chặn tải lên).
                  </span>
                </label>

                <Input
                  label="Tiêu đề bài nghe *"
                  placeholder="Ví dụ: Họp dự án quý 4 — Part 3"
                  disabled={isUploading || isCreatingMp4Lesson}
                  error={mp4Form.formState.errors.title?.message}
                  {...mp4Form.register('title')}
                />

                <div className="space-y-1.5">
                  <label
                    htmlFor="mp4-description"
                    className="block text-sm font-bold text-foreground"
                  >
                    Mô tả (tùy chọn)
                  </label>
                  <textarea
                    id="mp4-description"
                    rows={3}
                    placeholder="Ghi chú ngắn về nội dung bài nghe..."
                    disabled={isUploading || isCreatingMp4Lesson}
                    className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50"
                    {...mp4Form.register('description')}
                  />
                  {mp4Form.formState.errors.description?.message && (
                    <p
                      className="inline-block rounded-sm border border-border bg-destructive/50 px-2 py-0.5 text-xs font-bold text-destructive-foreground"
                      role="alert"
                    >
                      {mp4Form.formState.errors.description.message}
                    </p>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <Select
                    id="mp4-topic"
                    label="Chủ đề (tùy chọn)"
                    disabled={isUploading || isCreatingMp4Lesson}
                    options={TOPIC_OPTIONS}
                    {...mp4Form.register('topic')}
                  />
                  <Select
                    id="mp4-level"
                    label="Trình độ (tùy chọn)"
                    disabled={isUploading || isCreatingMp4Lesson}
                    options={LEVEL_OPTIONS}
                    {...mp4Form.register('level')}
                  />
                </div>

                <div className="rounded-md border border-border bg-muted/60 p-4 space-y-2">
                  <label className="flex items-start gap-2.5 text-sm text-foreground cursor-pointer">
                    <input
                      type="checkbox"
                      className="mt-1 h-4 w-4 rounded-sm border-border"
                      disabled={isUploading || isCreatingMp4Lesson}
                      {...mp4Form.register('rightsConfirmed')}
                    />
                    <span className="font-medium leading-relaxed">
                      Tôi xác nhận có quyền sử dụng hợp pháp nội dung này cho mục đích học tập cá nhân (bắt buộc).
                    </span>
                  </label>
                  {mp4Form.formState.errors.rightsConfirmed?.message && (
                    <p
                      className="inline-block rounded-sm border border-border bg-destructive/50 px-2 py-0.5 text-xs font-bold text-destructive-foreground"
                      role="alert"
                    >
                      {mp4Form.formState.errors.rightsConfirmed.message}
                    </p>
                  )}
                </div>

                {mp4SubmitError && (
                  <Alert type="error" title="Không thể tạo bài nghe">
                    {mp4SubmitError}
                  </Alert>
                )}

                <div className="flex flex-wrap items-center justify-end gap-3 pt-2">
                  <Button
                    type="submit"
                    variant="primary"
                    size="lg"
                    isLoading={isUploading || isCreatingMp4Lesson}
                    disabled={isUploading || isCreatingMp4Lesson}
                  >
                    {readyMediaId
                      ? 'Hoàn tất tạo bài nghe'
                      : isUploading
                        ? 'Đang tải video...'
                        : 'Tải lên & Tạo bài nghe'}
                  </Button>
                </div>
              </form>
            </Tabs.Content>

            <Tabs.Content value="YOUTUBE" className="focus-visible:outline-none">
              <form
                onSubmit={youtubeForm.handleSubmit(onSubmitYoutube)}
                className="space-y-5"
                noValidate
              >
                <Input
                  label="Liên kết YouTube *"
                  placeholder="https://www.youtube.com/watch?v=..."
                  disabled={isCreatingYoutubeLesson}
                  error={youtubeForm.formState.errors.youtubeUrl?.message}
                  {...youtubeForm.register('youtubeUrl')}
                />
                <p className="text-xs text-ink-muted -mt-3">
                  Chấp nhận liên kết <code className="font-mono">https://</code> chính thức (youtube.com, youtu.be, shorts). Bài YouTube không tính vào dung lượng MP4.
                </p>

                <Input
                  label="Tiêu đề bài nghe *"
                  placeholder="Ví dụ: TOEIC Listening Practice — Business Meeting"
                  disabled={isCreatingYoutubeLesson}
                  error={youtubeForm.formState.errors.title?.message}
                  {...youtubeForm.register('title')}
                />

                <div className="space-y-1.5">
                  <label
                    htmlFor="yt-description"
                    className="block text-sm font-bold text-foreground"
                  >
                    Mô tả (tùy chọn)
                  </label>
                  <textarea
                    id="yt-description"
                    rows={3}
                    placeholder="Ghi chú ngắn về nội dung video..."
                    disabled={isCreatingYoutubeLesson}
                    className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50"
                    {...youtubeForm.register('description')}
                  />
                  {youtubeForm.formState.errors.description?.message && (
                    <p
                      className="inline-block rounded-sm border border-border bg-destructive/50 px-2 py-0.5 text-xs font-bold text-destructive-foreground"
                      role="alert"
                    >
                      {youtubeForm.formState.errors.description.message}
                    </p>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <Select
                    id="yt-topic"
                    label="Chủ đề (tùy chọn)"
                    disabled={isCreatingYoutubeLesson}
                    options={TOPIC_OPTIONS}
                    {...youtubeForm.register('topic')}
                  />
                  <Select
                    id="yt-level"
                    label="Trình độ (tùy chọn)"
                    disabled={isCreatingYoutubeLesson}
                    options={LEVEL_OPTIONS}
                    {...youtubeForm.register('level')}
                  />
                </div>

                <div className="rounded-md border border-border bg-muted/60 p-4 space-y-2">
                  <label className="flex items-start gap-2.5 text-sm text-foreground cursor-pointer">
                    <input
                      type="checkbox"
                      className="mt-1 h-4 w-4 rounded-sm border-border"
                      disabled={isCreatingYoutubeLesson}
                      {...youtubeForm.register('rightsConfirmed')}
                    />
                    <span className="font-medium leading-relaxed">
                      Tôi xác nhận sử dụng video này đúng mục đích học tập cá nhân và tuân thủ Điều khoản dịch vụ của YouTube (bắt buộc).
                    </span>
                  </label>
                  {youtubeForm.formState.errors.rightsConfirmed?.message && (
                    <p
                      className="inline-block rounded-sm border border-border bg-destructive/50 px-2 py-0.5 text-xs font-bold text-destructive-foreground"
                      role="alert"
                    >
                      {youtubeForm.formState.errors.rightsConfirmed.message}
                    </p>
                  )}
                </div>

                {youtubeSubmitError && (
                  <Alert type="error" title="Không thể thêm bài YouTube">
                    {youtubeSubmitError}
                  </Alert>
                )}

                <div className="flex flex-wrap items-center justify-end gap-3 pt-2">
                  <Button
                    type="submit"
                    variant="primary"
                    size="lg"
                    isLoading={isCreatingYoutubeLesson}
                    disabled={isCreatingYoutubeLesson}
                  >
                    Tạo bài nghe YouTube
                  </Button>
                </div>
              </form>
            </Tabs.Content>
          </CardContent>
        </Tabs.Root>
      </Card>
    </div>
  );
}
