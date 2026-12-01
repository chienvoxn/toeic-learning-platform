import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, BookOpen, RefreshCw } from 'lucide-react';
import {
  extractListeningErrorPayload,
  getLesson,
  getTranscript,
  putTranscript,
} from '@/api/listening';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import { DictationModePanel } from '@/features/listening/dictation/DictationModePanel';
import { getListeningErrorMessage } from '@/features/listening/errors';
import {
  formatTimeSeconds,
  LEVEL_LABELS,
  TOPIC_LABELS,
} from '@/features/listening/format';
import { LoopControls, LoopState } from '@/features/listening/LoopControls';
import { NotesPanel } from '@/features/listening/NotesPanel';
import { PlayerShell } from '@/features/listening/PlayerShell';
import { PlayerAdapter } from '@/features/listening/player/PlayerAdapter';
import { RateSelect } from '@/features/listening/RateSelect';
import { SourceBadge } from '@/features/listening/SourceBadge';
import { TranscriptEditor } from '@/features/listening/TranscriptEditor';
import { TranscriptPanel } from '@/features/listening/TranscriptPanel';
import { useListeningProgress } from '@/features/listening/useListeningProgress';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { YoutubeFooter } from '@/features/listening/YoutubeFooter';
import { TranscriptSegment } from '@/types/listening';

export function ListeningPlayerPage() {
  return (
    <WithListeningQueryClient>
      <ListeningPlayerPageContent />
    </WithListeningQueryClient>
  );
}

function ListeningPlayerPageContent() {
  const { lessonId = '' } = useParams<{ lessonId: string }>();
  const queryClient = useQueryClient();

  const [adapter, setAdapter] = useState<PlayerAdapter | null>(null);
  const [currentTimeSec, setCurrentTimeSec] = useState(0);
  const [durationSec, setDurationSec] = useState(0);
  const [availableRates, setAvailableRates] = useState<readonly number[]>([]);
  const [playbackRate, setPlaybackRate] = useState<number>(1);
  const [isEditingTranscript, setIsEditingTranscript] = useState(false);
  const [isDictationMode, setIsDictationMode] = useState(false);
  const [dictationRestorePositionSec, setDictationRestorePositionSec] = useState(0);
  const [unavailableMessage, setUnavailableMessage] = useState<string | null>(null);
  const [loop, setLoop] = useState<LoopState>({
    startSec: null,
    endSec: null,
    enabled: false,
  });

  const loopRef = useRef<LoopState>(loop);
  loopRef.current = loop;
  const playbackRateRef = useRef<number>(playbackRate);
  playbackRateRef.current = playbackRate;
  const lastLoopSeekAtRef = useRef<number>(0);

  const lessonQuery = useQuery({
    queryKey: ['listening', 'lesson', lessonId],
    enabled: Boolean(lessonId),
    queryFn: () => getLesson(lessonId),
  });

  const transcriptQuery = useQuery({
    queryKey: ['listening', 'transcript', lessonId],
    enabled: Boolean(lessonId) && lessonQuery.isSuccess,
    queryFn: () => getTranscript(lessonId),
  });

  useEffect(() => {
    setIsDictationMode(false);
  }, [lessonId]);

  const {
    initialProgress,
    saveWarning,
    recordRateChange,
    recordUserSeek,
    flushProgressNow,
  } = useListeningProgress({
    lessonId,
    adapter,
    enabled: lessonQuery.isSuccess && !unavailableMessage && !isDictationMode,
  });

  useEffect(() => {
    if (initialProgress?.playbackRate && initialProgress.playbackRate > 0) {
      setPlaybackRate(initialProgress.playbackRate);
      playbackRateRef.current = initialProgress.playbackRate;
    }
  }, [initialProgress?.playbackRate]);

  useEffect(() => {
    if (!adapter) {
      setAvailableRates([]);
      return;
    }

    setAvailableRates(adapter.availableRates);
    if (adapter.sourceType === 'UPLOAD') {
      adapter.setRate(playbackRateRef.current);
    }
    const currentRate = adapter.getRate();
    if (currentRate > 0) {
      setPlaybackRate(currentRate);
      playbackRateRef.current = currentRate;
    }

    const offRates = adapter.onRatesChange((nextRates) => {
      setAvailableRates(nextRates);
      const desired = playbackRateRef.current;
      if (nextRates.includes(desired)) {
        adapter.setRate(desired);
        setPlaybackRate(desired);
      } else if (nextRates.length > 0 && !nextRates.includes(adapter.getRate())) {
        const fallback = nextRates.includes(1) ? 1 : nextRates[0];
        setPlaybackRate(fallback);
        playbackRateRef.current = fallback;
      }
    });

    const offTime = adapter.onTimeUpdate((time, duration) => {
      setCurrentTimeSec(time);
      if (duration > 0) {
        setDurationSec(duration);
      }
      const activeLoop = loopRef.current;
      if (
        activeLoop.enabled &&
        activeLoop.startSec !== null &&
        activeLoop.endSec !== null &&
        activeLoop.endSec > activeLoop.startSec &&
        time >= activeLoop.endSec
      ) {
        const now = Date.now();
        if (now - lastLoopSeekAtRef.current > 250) {
          lastLoopSeekAtRef.current = now;
          adapter.seek(activeLoop.startSec);
        }
      }
    });

    return () => {
      offRates();
      offTime();
    };
  }, [adapter]);

  const putTranscriptMutation = useMutation({
    mutationFn: ({ segments, version }: { segments: TranscriptSegment[]; version: number }) =>
      putTranscript(lessonId, { version, segments }),
    onSuccess: async (updated) => {
      queryClient.setQueryData(['listening', 'transcript', lessonId], updated);
      await queryClient.invalidateQueries({
        queryKey: ['listening', 'lesson', lessonId],
      });
      setIsEditingTranscript(false);
    },
  });

  const handleSeek = useCallback(
    (seconds: number) => {
      if (!adapter) return;
      recordUserSeek();
      adapter.seek(seconds);
      setCurrentTimeSec(Math.max(0, seconds));
    },
    [adapter, recordUserSeek]
  );

  const handleSeekRelative = useCallback(
    (deltaSeconds: number) => {
      if (!adapter) return;
      const target = Math.max(0, adapter.currentTime + deltaSeconds);
      recordUserSeek();
      adapter.seek(target);
      setCurrentTimeSec(target);
    },
    [adapter, recordUserSeek]
  );

  const handleRateChange = useCallback(
    (nextRate: number) => {
      setPlaybackRate(nextRate);
      playbackRateRef.current = nextRate;
      adapter?.setRate(nextRate);
      recordRateChange(nextRate);
    },
    [adapter, recordRateChange]
  );

  const handleReloadTranscript = useCallback(async () => {
    const [latest] = await Promise.all([
      transcriptQuery.refetch(),
      lessonQuery.refetch(),
    ]);
    if (!latest.isSuccess) throw latest.error;
    return latest.data.version;
  }, [transcriptQuery, lessonQuery]);

  if (lessonQuery.isLoading) {
    return (
      <div className="space-y-6" aria-label="Đang tải bài nghe">
        <SkeletonLoader className="h-32 w-full rounded-lg" />
        <SkeletonLoader className="w-full aspect-video min-h-[200px] rounded-lg" />
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <SkeletonLoader className="h-64 w-full rounded-lg" />
          <SkeletonLoader className="h-64 w-full rounded-lg" />
        </div>
      </div>
    );
  }

  if (lessonQuery.isError) {
    const payload = extractListeningErrorPayload(lessonQuery.error);
    const isNotFound = payload?.status === 404 || payload?.code === 'NOT_FOUND';
    const isGone =
      payload?.status === 410 ||
      payload?.code === 'LESSON_UNAVAILABLE' ||
      payload?.code === 'MEDIA_UNAVAILABLE';

    return (
      <div className="space-y-6">
        <PageHeroBanner
          badgeText="Listening Studio"
          title={
            isNotFound
              ? 'Không tìm thấy bài nghe'
              : isGone
                ? 'Bài nghe không còn khả dụng'
                : 'Không thể tải bài nghe'
          }
          description="Vui lòng quay lại thư viện bài nghe cá nhân của bạn."
          actions={
            <Link
              to="/learner/listening"
              className="inline-flex items-center justify-center gap-2 h-10 px-4 rounded-md border-[1.5px] border-border bg-surface text-sm font-bold text-foreground hover:bg-muted transition-colors"
            >
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              Về thư viện
            </Link>
          }
        />

        <Alert
          type="error"
          title={
            isNotFound
              ? 'Không tìm thấy bài nghe'
              : isGone
                ? 'Bài nghe không còn khả dụng'
                : 'Lỗi tải dữ liệu'
          }
        >
          <div className="space-y-3">
            <p>
              {isNotFound
                ? 'Bài nghe không tồn tại, đã bị xóa hoặc bạn không có quyền truy cập.'
                : isGone
                  ? 'Bài nghe này hiện không còn khả dụng để phát.'
                  : getListeningErrorMessage(lessonQuery.error)}
            </p>
            {!isNotFound && !isGone && (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => void lessonQuery.refetch()}
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Thử lại
              </Button>
            )}
          </div>
        </Alert>
      </div>
    );
  }

  const lesson = lessonQuery.data;
  if (!lesson) {
    return null;
  }

  const transcriptSegments = transcriptQuery.data?.segments ?? [];
  const transcriptVersion = transcriptQuery.data?.version ?? lesson.version;

  return (
    <div className="space-y-6">
      <PageHeroBanner
        badgeText="Listening Studio"
        title={lesson.title}
        description={
          lesson.description ||
          'Luyện nghe chủ động với tốc độ phát, lặp đoạn A-B, transcript tương tác và ghi chú theo mốc thời gian.'
        }
        actions={
          <Link
            to="/learner/listening"
            className="inline-flex items-center justify-center gap-2 h-10 px-4 rounded-md border-[1.5px] border-border bg-surface text-sm font-bold text-foreground hover:bg-muted transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            Về thư viện
          </Link>
        }
      />

      <div className="flex flex-wrap items-center gap-2">
        <SourceBadge sourceType={lesson.source.type} />
        {lesson.topic && (
          <Badge variant="outline">
            {TOPIC_LABELS[lesson.topic] ?? lesson.topic}
          </Badge>
        )}
        {lesson.level && (
          <Badge variant="outline">
            {LEVEL_LABELS[lesson.level] ?? lesson.level}
          </Badge>
        )}
        <Badge variant="outline" className="font-mono">
          {formatTimeSeconds(currentTimeSec)}
          {durationSec > 0 ? ` / ${formatTimeSeconds(durationSec)}` : ''}
        </Badge>
        {initialProgress && initialProgress.lastPositionMs > 0 && (
          <Badge variant="secondary" className="font-mono">
            Tiếp tục từ {formatTimeSeconds(initialProgress.lastPositionMs / 1000)}
          </Badge>
        )}
        {transcriptQuery.isSuccess &&
          transcriptQuery.data?.version === lesson.version &&
          transcriptSegments.length >= 1 &&
          !isDictationMode && (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={async () => {
              await flushProgressNow(false);
              const fallbackSec =
                initialProgress && initialProgress.lastPositionMs > 0
                  ? initialProgress.lastPositionMs / 1000
                  : 0;
              const capturedSec =
                adapter && Number.isFinite(adapter.currentTime)
                  ? adapter.currentTime
                  : fallbackSec;
              setDictationRestorePositionSec(capturedSec);
              setIsDictationMode(true);
            }}
          >
            Chép chính tả
          </Button>
        )}
      </div>

      {saveWarning && (
        <Alert type="warning" title="Đồng bộ tiến độ tạm gián đoạn">
          {saveWarning}
        </Alert>
      )}

      {unavailableMessage && (
        <Alert type="error" title="Bài nghe không còn khả dụng">
          {unavailableMessage}
        </Alert>
      )}

      <PlayerShell
        lesson={lesson}
        initialPositionSec={
          initialProgress && initialProgress.lastPositionMs > 0
            ? initialProgress.lastPositionMs / 1000
            : 0
        }
        initialRate={playbackRate}
        onAdapterReady={setAdapter}
        onUnavailable={(msg) => setUnavailableMessage(msg)}
      />

      {isDictationMode && transcriptSegments.length >= 1 && (
        <DictationModePanel
          lessonId={lessonId}
          lessonVersion={lesson.version}
          mediaId={lesson.source.media?.mediaId ?? null}
          sourceType={lesson.source.type}
          adapter={adapter}
          durationSec={durationSec}
          segments={transcriptSegments}
          restorePositionSec={dictationRestorePositionSec}
          onExit={() => setIsDictationMode(false)}
        />
      )}

      {/* Playback controls strictly OUTSIDE the player region (never overlapping iframe/video) */}
      <div className="grid grid-cols-1 lg:grid-cols-[1fr_220px] gap-4 items-center">
        <LoopControls
          currentTime={currentTimeSec}
          loop={loop}
          disabled={!adapter}
          onSeekRelative={handleSeekRelative}
          onSetStart={(sec) =>
            setLoop((prev) => ({
              ...prev,
              startSec: sec,
              enabled: prev.endSec !== null && prev.endSec > sec ? prev.enabled : false,
            }))
          }
          onSetEnd={(sec) =>
            setLoop((prev) => ({
              ...prev,
              endSec: sec,
              enabled: prev.startSec !== null && sec > prev.startSec ? prev.enabled : false,
            }))
          }
          onToggleEnabled={() =>
            setLoop((prev) => ({ ...prev, enabled: !prev.enabled }))
          }
          onClear={() => setLoop({ startSec: null, endSec: null, enabled: false })}
        />

        <div className="rounded-lg border-[1.5px] border-border bg-surface p-3.5 shadow-brutal-sm">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-bold uppercase tracking-wider text-ink-muted">
              Tốc độ
            </span>
            <RateSelect
              className="w-32"
              rates={availableRates}
              value={playbackRate}
              onChange={handleRateChange}
              disabled={!adapter || availableRates.length === 0}
            />
          </div>
        </div>
      </div>

      {lesson.source.type === 'YOUTUBE' && <YoutubeFooter />}

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <Card variant="default">
          <CardHeader className="pb-3">
            <CardTitle className="flex items-center gap-2 text-base">
              <BookOpen className="h-4 w-4" aria-hidden="true" />
              Transcript bài nghe
            </CardTitle>
          </CardHeader>
          <CardContent>
            {isEditingTranscript && lesson.isOwner ? (
              <TranscriptEditor
                initialSegments={transcriptSegments}
                version={transcriptVersion}
                isSaving={putTranscriptMutation.isPending}
                onSave={async (segments, version) => {
                  await putTranscriptMutation.mutateAsync({ segments, version });
                }}
                onReloadLatest={handleReloadTranscript}
                onCancel={() => setIsEditingTranscript(false)}
              />
            ) : (
              <TranscriptPanel
                segments={transcriptSegments}
                currentTimeSec={currentTimeSec}
                isLoading={transcriptQuery.isLoading}
                isError={transcriptQuery.isError}
                errorMessage={
                  transcriptQuery.error
                    ? getListeningErrorMessage(transcriptQuery.error)
                    : undefined
                }
                onRetry={() => void transcriptQuery.refetch()}
                onSeek={handleSeek}
                isOwner={lesson.isOwner}
                onOpenEditor={() => setIsEditingTranscript(true)}
              />
            )}
          </CardContent>
        </Card>

        <Card variant="default">
          <CardHeader className="pb-3">
            <CardTitle className="text-base">Ghi chú cá nhân</CardTitle>
          </CardHeader>
          <CardContent>
            <NotesPanel
              lessonId={lesson.id}
              currentTimeSec={currentTimeSec}
              getCurrentTime={() => adapter?.currentTime ?? currentTimeSec}
              onSeek={handleSeek}
            />
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
