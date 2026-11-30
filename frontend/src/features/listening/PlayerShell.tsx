import { useCallback, useEffect, useRef, useState } from 'react';
import { ExternalLink, RefreshCw } from 'lucide-react';
import {
  extractListeningErrorPayload,
  startLessonPlayback,
} from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { LessonDetail, YoutubePlayback } from '@/types/listening';
import { getListeningErrorMessage, mapListeningErrorCode } from './errors';
import { getYoutubeUnembeddableMessage } from './format';
import {
  playbackRegistry,
  PlaybackSessionState,
} from './playbackSession';
import { HtmlVideoAdapter } from './player/HtmlVideoAdapter';
import { loadYoutubeIframeApi } from './player/loadYoutubeApi';
import { PlayerAdapter, PlayerErrorEvent } from './player/PlayerAdapter';
import { YoutubeAdapter } from './player/YoutubeAdapter';

export interface PlayerShellProps {
  lesson: LessonDetail;
  initialPositionSec?: number;
  initialRate?: number;
  onAdapterReady: (adapter: PlayerAdapter | null) => void;
  onUnavailable?: (message: string) => void;
}

type ShellStatus =
  | { kind: 'loading' }
  | { kind: 'ready' }
  | { kind: 'unembeddable'; youtube: YoutubePlayback }
  | { kind: 'unavailable'; message: string }
  | { kind: 'forbidden'; message: string }
  | { kind: 'retry_exhausted'; message: string }
  | { kind: 'error'; message: string; retryable: boolean; watchUrl?: string };

export function PlayerShell({
  lesson,
  initialPositionSec = 0,
  initialRate = 1,
  onAdapterReady,
  onUnavailable,
}: PlayerShellProps) {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const ytContainerRef = useRef<HTMLDivElement | null>(null);
  const adapterRef = useRef<PlayerAdapter | null>(null);
  const recoveringRef = useRef<boolean>(false);
  const resumePositionAppliedRef = useRef<boolean>(false);
  const resumeRateAppliedRef = useRef<boolean>(false);
  const initialPositionRef = useRef<number>(initialPositionSec);
  const initialRateRef = useRef<number>(initialRate);
  const onAdapterReadyRef = useRef(onAdapterReady);
  const onUnavailableRef = useRef(onUnavailable);

  initialPositionRef.current = initialPositionSec;
  initialRateRef.current = initialRate;
  onAdapterReadyRef.current = onAdapterReady;
  onUnavailableRef.current = onUnavailable;

  const [status, setStatus] = useState<ShellStatus>({ kind: 'loading' });
  const [hasMountedYoutube, setHasMountedYoutube] = useState(false);
  const [sessionState, setSessionState] = useState<PlaybackSessionState | null>(null);
  const [reloadCounter, setReloadCounter] = useState(0);

  const mediaId = lesson.source.media?.mediaId ?? null;

  const applyInitialSeekAndRate = useCallback((adapter: PlayerAdapter) => {
    if (!resumePositionAppliedRef.current && initialPositionRef.current > 0) {
      if (adapter.sourceType !== 'UPLOAD' || (videoRef.current && videoRef.current.readyState >= 1)) {
        adapter.seek(initialPositionRef.current);
        resumePositionAppliedRef.current = true;
      }
    }
    if (!resumeRateAppliedRef.current && initialRateRef.current && initialRateRef.current !== 1) {
      adapter.setRate(initialRateRef.current);
      resumeRateAppliedRef.current = true;
    }
  }, []);

  // Re-apply initial resume position/rate if progress finishes loading slightly after adapter is ready
  useEffect(() => {
    const adapter = adapterRef.current;
    if (!adapter) return;
    applyInitialSeekAndRate(adapter);
  }, [initialPositionSec, initialRate, applyInitialSeekAndRate]);

  // UPLOAD playback lifecycle via PlaybackSessionManager + HtmlVideoAdapter
  useEffect(() => {
    if (lesson.source.type !== 'UPLOAD' || !mediaId) {
      return;
    }

    const videoEl = videoRef.current;
    if (!videoEl) {
      return;
    }

    let cancelled = false;
    resumePositionAppliedRef.current = false;
    resumeRateAppliedRef.current = false;
    recoveringRef.current = false;
    setStatus({ kind: 'loading' });

    const adapter = new HtmlVideoAdapter(videoEl);
    adapterRef.current = adapter;
    onAdapterReadyRef.current(adapter);

    const handleTerminal = (
      terminalStatus: 'UNAVAILABLE' | 'FORBIDDEN' | 'RETRY_EXHAUSTED',
      error: unknown
    ) => {
      if (cancelled) return;
      if (terminalStatus === 'UNAVAILABLE') {
        const payload = extractListeningErrorPayload(error);
        const message = payload?.code
          ? mapListeningErrorCode(payload.code, payload.details)
          : 'Bài nghe này hiện không còn khả dụng.';
        setStatus({ kind: 'unavailable', message });
        onUnavailableRef.current?.(message);
        return;
      }
      if (terminalStatus === 'FORBIDDEN') {
        const message = getListeningErrorMessage(error);
        setStatus({ kind: 'forbidden', message });
        return;
      }
      setStatus({
        kind: 'retry_exhausted',
        message: 'Không thể khôi phục luồng phát video sau nhiều lần thử.',
      });
    };

    const runRecovery = async (manual: boolean) => {
      if (cancelled || recoveringRef.current) {
        return;
      }
      recoveringRef.current = true;
      const wasPlaying = !videoEl.paused && !videoEl.ended;
      const savedRate = adapter.getRate();

      try {
        const result = await playbackRegistry.recover(mediaId, {
          getCurrentTime: () => adapter.currentTime,
          manual,
        });
        if (cancelled) return;

        if (!result.recovered) {
          if (result.status === 'RETRY_EXHAUSTED') {
            handleTerminal('RETRY_EXHAUSTED', result.error);
          } else if (result.status === 'FORBIDDEN') {
            handleTerminal('FORBIDDEN', result.error);
          } else if (result.status === 'UNAVAILABLE') {
            handleTerminal('UNAVAILABLE', result.error);
          }
          return;
        }

        const restoreAfterLoad = () => {
          if (cancelled) return;
          if (result.seekToSeconds > 0) {
            adapter.seek(result.seekToSeconds);
          }
          adapter.setRate(savedRate);
          setStatus({ kind: 'ready' });
          if (wasPlaying) {
            void Promise.resolve(adapter.play()).catch(() => undefined);
          }
        };

        // Force media element reload with refreshed cookie even if URL string is identical
        videoEl.src = result.url;
        videoEl.load?.();
        if (videoEl.readyState >= 1) {
          restoreAfterLoad();
        } else {
          videoEl.addEventListener('loadedmetadata', restoreAfterLoad, { once: true });
        }
      } finally {
        recoveringRef.current = false;
      }
    };

    const offError = adapter.onError((event: PlayerErrorEvent) => {
      if (cancelled || !event.recoverable) return;
      void runRecovery(false);
    });

    const applyInitialSeekAndRateRefLocal = applyInitialSeekAndRate;
    const onLoadedMetaInitial = () => {
      if (cancelled) return;
      applyInitialSeekAndRateRefLocal(adapter);
    };
    videoEl.addEventListener('loadedmetadata', onLoadedMetaInitial, { once: true });

    void playbackRegistry
      .start({
        mediaId,
        lessonId: lesson.id,
        fetchPlayback: () => startLessonPlayback(lesson.id),
        onUrlChange: (url) => {
          if (cancelled) return;
          if (videoEl.getAttribute('src') !== url && videoEl.src !== url) {
            videoEl.src = url;
          }
          setStatus({ kind: 'ready' });
        },
        onStateChange: (nextState) => {
          if (!cancelled) {
            setSessionState(nextState);
          }
        },
        onTerminalError: handleTerminal,
      })
      .catch((error) => {
        if (cancelled) return;
        const payload = extractListeningErrorPayload(error);
        if (payload?.status === 410 || payload?.status === 404) {
          handleTerminal('UNAVAILABLE', error);
          return;
        }
        if (payload?.status === 403) {
          handleTerminal('FORBIDDEN', error);
          return;
        }
        setStatus({
          kind: 'error',
          message: getListeningErrorMessage(error),
          retryable: true,
        });
      });

    return () => {
      cancelled = true;
      offError();
      videoEl.removeEventListener('loadedmetadata', onLoadedMetaInitial);
      adapter.destroy();
      adapterRef.current = null;
      onAdapterReadyRef.current(null);
      void playbackRegistry.stop(mediaId);
    };
  }, [lesson.id, lesson.source.type, mediaId, reloadCounter]);

  // YOUTUBE playback lifecycle (DOES NOT use playbackSession; lazy-loads iframe_api ONLY when embed=true)
  useEffect(() => {
    if (lesson.source.type !== 'YOUTUBE') {
      return;
    }

    let cancelled = false;
    let activeAdapter: YoutubeAdapter | null = null;
    let offYtError: (() => void) | null = null;
    resumePositionAppliedRef.current = false;
    resumeRateAppliedRef.current = false;
    setHasMountedYoutube(false);
    setStatus({ kind: 'loading' });

    const setupYoutube = async () => {
      try {
        const response = await startLessonPlayback(lesson.id);
        if (cancelled) return;

        if (response.sourceType !== 'YOUTUBE') {
          setStatus({
            kind: 'unavailable',
            message: 'Nguồn phát bài nghe không hợp lệ.',
          });
          return;
        }

        if (!response.youtube.embed) {
          setStatus({ kind: 'unembeddable', youtube: response.youtube });
          return;
        }

        const yt = await loadYoutubeIframeApi();
        if (cancelled || !ytContainerRef.current) return;

        activeAdapter = new YoutubeAdapter({
          container: ytContainerRef.current,
          yt,
          videoId: response.youtube.videoId,
          initialRate: initialRateRef.current,
          startSeconds: initialPositionRef.current,
        });
        if (initialPositionRef.current > 0) {
          resumePositionAppliedRef.current = true;
        }
        if (initialRateRef.current && initialRateRef.current !== 1) {
          resumeRateAppliedRef.current = true;
        }

        offYtError = activeAdapter.onError((err) => {
          if (cancelled) return;
          setStatus({
            kind: 'error',
            message: err.message,
            retryable: false,
            watchUrl: response.youtube.watchUrl,
          });
        });

        adapterRef.current = activeAdapter;
        setHasMountedYoutube(true);
        onAdapterReadyRef.current(activeAdapter);
        setStatus({ kind: 'ready' });
      } catch (error) {
        if (cancelled) return;
        const payload = extractListeningErrorPayload(error);
        if (payload?.status === 404 || payload?.status === 410) {
          const msg = payload.code
            ? mapListeningErrorCode(payload.code, payload.details)
            : 'Bài nghe này hiện không còn khả dụng.';
          setStatus({ kind: 'unavailable', message: msg });
          onUnavailableRef.current?.(msg);
          return;
        }
        if (payload?.status === 403) {
          setStatus({
            kind: 'forbidden',
            message: getListeningErrorMessage(error),
          });
          return;
        }
        setStatus({
          kind: 'error',
          message: getListeningErrorMessage(error),
          retryable: true,
        });
      }
    };

    void setupYoutube();

    return () => {
      cancelled = true;
      offYtError?.();
      activeAdapter?.destroy();
      adapterRef.current = null;
      onAdapterReadyRef.current(null);
    };
  }, [lesson.id, lesson.source.type, reloadCounter]);

  const handleManualRecover = () => {
    if (lesson.source.type === 'UPLOAD' && mediaId && status.kind === 'retry_exhausted') {
      const videoEl = videoRef.current;
      const adapter = adapterRef.current;
      if (!videoEl || !adapter) {
        setReloadCounter((c) => c + 1);
        return;
      }
      setStatus({ kind: 'loading' });
      void playbackRegistry
        .recover(mediaId, {
          getCurrentTime: () => adapter.currentTime,
          manual: true,
        })
        .then((res) => {
          if (!res.recovered) {
            if (res.status === 'UNAVAILABLE') {
              setStatus({
                kind: 'unavailable',
                message: 'Bài nghe này hiện không còn khả dụng.',
              });
            } else if (res.status === 'FORBIDDEN') {
              setStatus({
                kind: 'forbidden',
                message: getListeningErrorMessage(res.error),
              });
            } else {
              setStatus({
                kind: 'retry_exhausted',
                message: 'Vẫn chưa thể khôi phục luồng phát. Vui lòng thử lại sau.',
              });
            }
            return;
          }
          const savedRate = adapter.getRate();
          const onMeta = () => {
            if (res.seekToSeconds > 0) adapter.seek(res.seekToSeconds);
            adapter.setRate(savedRate);
            setStatus({ kind: 'ready' });
          };
          videoEl.src = res.url;
          videoEl.load?.();
          if (videoEl.readyState >= 1) {
            onMeta();
          } else {
            videoEl.addEventListener('loadedmetadata', onMeta, { once: true });
          }
        });
      return;
    }
    setReloadCounter((c) => c + 1);
  };

  if (lesson.source.type === 'YOUTUBE') {
    return (
      <div className="space-y-3">
        {status.kind === 'loading' && (
          <div className="space-y-2" aria-live="polite">
            <SkeletonLoader className="w-full aspect-video min-h-[200px] rounded-lg" />
            <p className="text-xs font-medium text-ink-muted">
              Đang kiểm tra khả năng phát và khởi tạo trình phát YouTube...
            </p>
          </div>
        )}

        {status.kind === 'unembeddable' && (
          <Alert type="warning" title="Không thể nhúng trình phát trực tiếp">
            <div className="space-y-3">
              <p>{getYoutubeUnembeddableMessage(status.youtube.reason)}</p>
              <a
                href={status.youtube.watchUrl}
                target="_blank"
                rel="noopener"
                className="inline-flex items-center gap-1.5 rounded-md border-2 border-border bg-primary px-4 py-2 text-sm font-bold text-primary-foreground shadow-brutal-sm hover:bg-primary-hover transition-colors"
              >
                Mở trên YouTube
                <ExternalLink className="h-4 w-4" aria-hidden="true" />
              </a>
            </div>
          </Alert>
        )}

        {status.kind === 'unavailable' && (
          <Alert type="error" title="Bài nghe không còn khả dụng">
            {status.message}
          </Alert>
        )}

        {status.kind === 'forbidden' && (
          <Alert type="error" title="Không có quyền phát">
            {status.message}
          </Alert>
        )}

        {/* Clean YouTube IFrame mount area with ZERO overlay elements and minimum 200x200 size */}
        <div
          ref={ytContainerRef}
          data-testid="youtube-player-container"
          className={
            hasMountedYoutube && (status.kind === 'ready' || status.kind === 'error')
              ? 'w-full min-w-[200px] min-h-[200px] aspect-video rounded-lg border-2 border-border bg-ink overflow-hidden shadow-brutal-sm'
              : 'hidden'
          }
        />

        {status.kind === 'error' && (
          <Alert type="error" title="Lỗi trình phát YouTube">
            <div className="space-y-3">
              <p>{status.message}</p>
              <div className="flex flex-wrap gap-2">
                {status.retryable && (
                  <Button type="button" variant="outline" size="sm" onClick={handleManualRecover}>
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Thử lại
                  </Button>
                )}
                {status.watchUrl && (
                  <a
                    href={status.watchUrl}
                    target="_blank"
                    rel="noopener"
                    className="inline-flex items-center gap-1.5 rounded-md border-[1.5px] border-border bg-surface px-3 py-1.5 text-xs font-bold text-foreground hover:bg-muted"
                  >
                    Mở trên YouTube
                    <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                  </a>
                )}
              </div>
            </div>
          </Alert>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-3">
      {status.kind === 'loading' && (
        <p className="text-xs font-medium text-ink-muted" aria-live="polite">
          Đang khởi tạo phiên phát bảo mật...
        </p>
      )}

      {sessionState?.status === 'RECOVERING' && (
        <Alert type="warning" title="Đang khôi phục phiên phát">
          Đang tự động gia hạn phiên phát và tiếp tục tại vị trí cũ...
        </Alert>
      )}

      {status.kind === 'unavailable' && (
        <Alert type="error" title="Bài nghe không còn khả dụng">
          {status.message}
        </Alert>
      )}

      {status.kind === 'forbidden' && (
        <Alert type="error" title="Không có quyền phát">
          {status.message}
        </Alert>
      )}

      {(status.kind === 'retry_exhausted' || status.kind === 'error') && (
        <Alert type="error" title="Gián đoạn phát video">
          <div className="space-y-3">
            <p>{status.message}</p>
            <Button type="button" variant="outline" size="sm" onClick={handleManualRecover}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Thử lại
            </Button>
          </div>
        </Alert>
      )}

      <div className="w-full min-w-[200px] min-h-[200px] aspect-video rounded-lg border-2 border-border bg-ink overflow-hidden shadow-brutal-sm">
        <video
          ref={videoRef}
          data-testid="listening-video-element"
          controls
          preload="metadata"
          playsInline
          className="w-full h-full object-contain"
          aria-label={`Trình phát video: ${lesson.title}`}
        />
      </div>
    </div>
  );
}
