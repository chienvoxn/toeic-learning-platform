import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Play, RotateCcw, Square, ChevronLeft, ChevronRight, LogOut } from 'lucide-react';
import {
  extractListeningErrorPayload,
  getLesson,
  startLessonPlayback,
} from '@/api/listening';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/atoms/Card';
import { Alert } from '@/components/molecules/Alert';
import { useAuth } from '@/features/auth/AuthContext';
import { playbackRegistry } from '@/features/listening/playbackSession';
import { PlayerAdapter } from '@/features/listening/player/PlayerAdapter';
import { TranscriptSegment } from '@/types/listening';
import {
  createDictationClipController,
  DictationClipController,
  DictationClipState,
  isSegmentWithinDuration,
  MAX_DICTATION_REPLAYS,
} from './dictationClipController';
import {
  computeDictationSummary,
  DictationSegmentResult,
  diffDictationTokens,
  MAX_DICTATION_INPUT_LENGTH,
} from './dictationScoring';

export interface DictationModePanelProps {
  lessonId: string;
  lessonVersion: number;
  mediaId: string | null;
  sourceType: 'UPLOAD' | 'YOUTUBE';
  adapter: PlayerAdapter | null;
  durationSec: number;
  segments: readonly TranscriptSegment[];
  restorePositionSec?: number;
  onExit: () => void;
}

const SESSION_INVALID_MESSAGE =
  'Bài nghe đã được cập nhật/không còn khả dụng, hãy bắt đầu lại';

export function DictationModePanel({
  lessonId,
  lessonVersion,
  sourceType,
  adapter,
  durationSec,
  segments,
  restorePositionSec,
  onExit,
}: DictationModePanelProps) {
  const { isAuthenticated, user } = useAuth();
  const initialVersionRef = useRef<number>(lessonVersion);
  const initialUserIdRef = useRef<string | undefined>(user?.userId);

  const [currentIndex, setCurrentIndex] = useState(0);
  const [inputsByIndex, setInputsByIndex] = useState<Record<number, string>>({});
  const [resultsByIndex, setResultsByIndex] = useState<Record<number, DictationSegmentResult>>({});
  const [sessionError, setSessionError] = useState<string | null>(null);
  const [clipState, setClipState] = useState<DictationClipState>({
    hasPlayedInitial: false,
    replaysUsed: 0,
    maxReplays: MAX_DICTATION_REPLAYS,
    isPlaying: false,
    canPlay: true,
  });

  const controllerRef = useRef<DictationClipController | null>(null);
  const checkingVersionRef = useRef(false);

  const playableSegments = useMemo(() => {
    return segments.filter((seg) =>
      isSegmentWithinDuration(seg.startMs / 1000, seg.endMs / 1000, durationSec)
    );
  }, [segments, durationSec]);

  const clearAllSessionData = useCallback(() => {
    controllerRef.current?.stop();
    setInputsByIndex({});
    setResultsByIndex({});
    setCurrentIndex(0);
  }, []);

  const invalidateSession = useCallback(() => {
    clearAllSessionData();
    setSessionError(SESSION_INVALID_MESSAGE);
  }, [clearAllSessionData]);

  // Reset only when lessonId changes
  useEffect(() => {
    initialVersionRef.current = lessonVersion;
    setSessionError(null);
    clearAllSessionData();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lessonId, clearAllSessionData]);

  // Invalidate session if lessonVersion changes within the same lessonId
  useEffect(() => {
    if (lessonVersion !== initialVersionRef.current) {
      invalidateSession();
    }
  }, [lessonVersion, invalidateSession]);

  // Logout or account switch cleanup
  useEffect(() => {
    if (!isAuthenticated || (initialUserIdRef.current && user?.userId !== initialUserIdRef.current)) {
      void playbackRegistry.stopAll();
      clearAllSessionData();
      onExit();
    }
  }, [isAuthenticated, user?.userId, clearAllSessionData, onExit]);

  // Page close / unmount cleanup
  useEffect(() => {
    const handlePageHide = () => {
      clearAllSessionData();
    };
    window.addEventListener('pagehide', handlePageHide);
    return () => {
      window.removeEventListener('pagehide', handlePageHide);
      clearAllSessionData();
    };
  }, [clearAllSessionData]);

  const isTerminalAuthOrGoneError = (err: unknown): boolean => {
    const payload = extractListeningErrorPayload(err);
    return (
      payload?.status === 404 ||
      payload?.status === 410 ||
      payload?.status === 401 ||
      payload?.status === 403
    );
  };

  const verifyLessonAndPlayback = useCallback(async () => {
    if (checkingVersionRef.current || sessionError) {
      return;
    }
    checkingVersionRef.current = true;
    try {
      const latest = await getLesson(lessonId);
      if (latest.version !== initialVersionRef.current) {
        invalidateSession();
        return;
      }
      if (sourceType === 'UPLOAD') {
        try {
          await startLessonPlayback(lessonId);
        } catch (playbackErr) {
          if (isTerminalAuthOrGoneError(playbackErr)) {
            invalidateSession();
          }
        }
      }
    } catch (err) {
      if (isTerminalAuthOrGoneError(err)) {
        invalidateSession();
      }
    } finally {
      checkingVersionRef.current = false;
    }
  }, [lessonId, sourceType, sessionError, invalidateSession]);

  // Setup clip controller on adapter
  useEffect(() => {
    if (!adapter || sessionError) {
      controllerRef.current?.destroy();
      controllerRef.current = null;
      return;
    }

    const ctrl = createDictationClipController(adapter, (nextState) => {
      setClipState(nextState);
    });
    controllerRef.current = ctrl;
    setClipState(ctrl.getState());

    const offError = adapter.onError(() => {
      void verifyLessonAndPlayback();
    });

    return () => {
      offError();
      ctrl.destroy();
      if (controllerRef.current === ctrl) {
        controllerRef.current = null;
      }
    };
  }, [adapter, sessionError, verifyLessonAndPlayback]);

  // Visibility & window focus handling
  useEffect(() => {
    const handleVisibility = () => {
      controllerRef.current?.handleVisibilityChange(document.hidden);
      if (!document.hidden && !sessionError) {
        void verifyLessonAndPlayback();
      }
    };
    const handleFocus = () => {
      if (!sessionError) {
        void verifyLessonAndPlayback();
      }
    };

    document.addEventListener('visibilitychange', handleVisibility);
    window.addEventListener('focus', handleFocus);
    return () => {
      document.removeEventListener('visibilitychange', handleVisibility);
      window.removeEventListener('focus', handleFocus);
    };
  }, [sessionError, verifyLessonAndPlayback]);

  const safeIndex =
    playableSegments.length === 0
      ? 0
      : Math.min(currentIndex, playableSegments.length - 1);
  const currentSegment = playableSegments[safeIndex] ?? null;

  const handleSelectSegment = (nextIndex: number) => {
    if (nextIndex < 0 || nextIndex >= playableSegments.length) return;
    controllerRef.current?.resetForNewSegment();
    setCurrentIndex(nextIndex);
  };

  const handlePlaySegment = () => {
    if (!currentSegment || !controllerRef.current || sessionError) return;
    void controllerRef.current.playSegment(
      currentSegment.startMs / 1000,
      currentSegment.endMs / 1000
    );
  };

  const handleStopSegment = () => {
    controllerRef.current?.stop();
  };

  const handleCheckSegment = () => {
    if (!currentSegment || sessionError) return;
    const actual = inputsByIndex[safeIndex] ?? '';
    const result = diffDictationTokens(currentSegment.text, actual);
    setResultsByIndex((prev) => ({
      ...prev,
      [safeIndex]: result,
    }));
  };

  const handleExit = () => {
    clearAllSessionData();
    if (adapter && typeof restorePositionSec === 'number') {
      adapter.seek(restorePositionSec);
    }
    setTimeout(() => {
      onExit();
    }, 0);
  };

  const summary = useMemo(() => {
    if (sessionError) {
      return null;
    }
    const list = Object.values(resultsByIndex);
    if (list.length === 0) return null;
    return computeDictationSummary(list);
  }, [resultsByIndex, sessionError]);

  const currentInput = inputsByIndex[safeIndex] ?? '';
  const currentResult = resultsByIndex[safeIndex] ?? null;
  const replaysRemaining = Math.max(0, MAX_DICTATION_REPLAYS - clipState.replaysUsed);

  return (
    <Card className="border-primary/30">
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-3">
        <div className="space-y-1">
          <CardTitle className="text-lg">Chế độ Chép chính tả (Dictation)</CardTitle>
          <p className="text-xs text-muted-foreground">
            Dữ liệu chỉ lưu tạm trong bộ nhớ trang và tự xóa khi rời chế độ. Không quy đổi số sang chữ.
          </p>
        </div>
        <Button type="button" variant="outline" size="sm" onClick={handleExit}>
          <LogOut className="h-4 w-4" aria-hidden="true" />
          Thoát Dictation
        </Button>
      </CardHeader>

      <CardContent className="space-y-4">
        {sessionError ? (
          <Alert type="error" title="Phiên chép chính tả đã kết thúc">
            <p>{sessionError}</p>
          </Alert>
        ) : playableSegments.length === 0 ? (
          <Alert type="warning" title="Không có đoạn hợp lệ">
            <p>Không có đoạn transcript nào nằm trong thời lượng của bài nghe.</p>
          </Alert>
        ) : (
          <>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Badge variant="outline">
                  Đoạn {safeIndex + 1} / {playableSegments.length}
                </Badge>
                <Badge variant="secondary">
                  Nghe lại còn: {replaysRemaining} / {MAX_DICTATION_REPLAYS}
                </Badge>
              </div>

              <div className="flex items-center gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => handleSelectSegment(safeIndex - 1)}
                  disabled={safeIndex === 0}
                  aria-label="Đoạn trước"
                >
                  <ChevronLeft className="h-4 w-4" aria-hidden="true" />
                  Đoạn trước
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => handleSelectSegment(safeIndex + 1)}
                  disabled={safeIndex >= playableSegments.length - 1}
                  aria-label="Đoạn tiếp theo"
                >
                  Đoạn tiếp theo
                  <ChevronRight className="h-4 w-4" aria-hidden="true" />
                </Button>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                variant="primary"
                size="sm"
                onClick={handlePlaySegment}
                disabled={!adapter || !clipState.canPlay || clipState.isPlaying}
              >
                {clipState.hasPlayedInitial ? (
                  <>
                    <RotateCcw className="h-4 w-4" aria-hidden="true" />
                    Nghe lại đoạn ({replaysRemaining})
                  </>
                ) : (
                  <>
                    <Play className="h-4 w-4" aria-hidden="true" />
                    Phát đoạn
                  </>
                )}
              </Button>
              {clipState.isPlaying && (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={handleStopSegment}
                >
                  <Square className="h-4 w-4" aria-hidden="true" />
                  Dừng đoạn
                </Button>
              )}
            </div>

            <div className="space-y-2">
              <label
                htmlFor="dictation-segment-input"
                className="block text-sm font-medium text-foreground"
              >
                Nội dung bạn nghe được (tối đa {MAX_DICTATION_INPUT_LENGTH} ký tự)
              </label>
              <textarea
                id="dictation-segment-input"
                rows={3}
                maxLength={MAX_DICTATION_INPUT_LENGTH}
                value={currentInput}
                onChange={(e) => {
                  const val = e.target.value.slice(0, MAX_DICTATION_INPUT_LENGTH);
                  setInputsByIndex((prev) => ({
                    ...prev,
                    [safeIndex]: val,
                  }));
                }}
                placeholder="Nhập câu bạn nghe được..."
                className="w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              />
              <div className="flex items-center justify-between">
                <span className="text-xs text-muted-foreground">
                  {currentInput.length} / {MAX_DICTATION_INPUT_LENGTH} ký tự
                </span>
                <Button type="button" variant="secondary" size="sm" onClick={handleCheckSegment}>
                  Kiểm tra
                </Button>
              </div>
            </div>

            {currentResult && (
              <div className="rounded-md border border-border bg-muted/30 p-3 space-y-2">
                <div className="flex items-center justify-between text-sm font-medium">
                  <span>Kết quả đoạn {safeIndex + 1}</span>
                  <span>
                    {currentResult.accuracy === null
                      ? 'Bỏ qua (0 từ)'
                      : `Độ chính xác: ${Math.round(currentResult.accuracy * 100)}% (${currentResult.matchedCount}/${currentResult.expectedCount})`}
                  </span>
                </div>
                <div className="flex flex-wrap gap-1.5 text-sm">
                  {currentResult.tokens.map((tok, idx) => (
                    <span
                      key={`${idx}-${tok.text}`}
                      className={
                        tok.status === 'match'
                          ? 'rounded bg-success/15 px-1.5 py-0.5 text-success'
                          : tok.status === 'missing'
                            ? 'rounded bg-destructive/15 px-1.5 py-0.5 text-destructive line-through'
                            : 'rounded bg-warning/15 px-1.5 py-0.5 text-warning'
                      }
                    >
                      {tok.text}
                    </span>
                  ))}
                </div>
              </div>
            )}

            {summary && summary.weightedAccuracy !== null && (
              <div className="rounded-md border border-primary/20 bg-primary/5 p-3 text-sm flex items-center justify-between">
                <span className="font-medium">Tổng kết phiên ({summary.scoredSegments} đoạn)</span>
                <span className="font-bold">
                  {Math.round(summary.weightedAccuracy * 100)}% ({summary.totalMatched}/{summary.totalExpected} từ)
                </span>
              </div>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}
