import {
  PlayerAdapter,
  PlayerErrorEvent,
  PlayerLifecycleState,
} from './PlayerAdapter';

export const HTML_VIDEO_PLAYBACK_RATES = [0.5, 0.75, 1, 1.25, 1.5, 2] as const;
const DEFAULT_STALL_TIMEOUT_MS = 8_000;

export interface HtmlVideoAdapterOptions {
  stallTimeoutMs?: number;
}

export class HtmlVideoAdapter implements PlayerAdapter {
  public readonly sourceType = 'UPLOAD' as const;
  public readonly availableRates: readonly number[] = HTML_VIDEO_PLAYBACK_RATES;

  private readonly video: HTMLVideoElement;
  private readonly stallTimeoutMs: number;
  private readonly endedListeners = new Set<() => void>();
  private readonly errorListeners = new Set<(error: PlayerErrorEvent) => void>();
  private readonly timeUpdateListeners = new Set<
    (currentTime: number, duration: number) => void
  >();
  private readonly stateChangeListeners = new Set<
    (state: PlayerLifecycleState) => void
  >();
  private readonly ratesChangeListeners = new Set<
    (rates: readonly number[]) => void
  >();

  private stallTimer: ReturnType<typeof setTimeout> | null = null;
  private desiredRate = 1;
  private lastKnownTime = 0;
  private lastKnownDuration = 0;
  private destroyed = false;

  constructor(video: HTMLVideoElement, options: HtmlVideoAdapterOptions = {}) {
    this.video = video;
    this.stallTimeoutMs = options.stallTimeoutMs ?? DEFAULT_STALL_TIMEOUT_MS;
    this.bindEvents();
  }

  get currentTime(): number {
    if (this.destroyed) {
      return this.lastKnownTime;
    }
    const t = this.video.currentTime;
    if (Number.isFinite(t) && t >= 0) {
      this.lastKnownTime = t;
      return t;
    }
    return this.lastKnownTime;
  }

  get duration(): number {
    if (this.destroyed) {
      return this.lastKnownDuration;
    }
    const d = this.video.duration;
    if (Number.isFinite(d) && d > 0) {
      this.lastKnownDuration = d;
      return d;
    }
    return this.lastKnownDuration;
  }

  play(): Promise<void> | void {
    if (this.destroyed) return;
    return this.video.play?.();
  }

  pause(): void {
    if (this.destroyed) return;
    this.clearStallTimer();
    this.video.pause?.();
  }

  seek(seconds: number): void {
    if (this.destroyed) return;
    const clamped = Math.max(0, Number.isFinite(seconds) ? seconds : 0);
    const max = this.duration > 0 ? this.duration : clamped;
    this.video.currentTime = Math.min(clamped, max);
    this.emitTimeUpdate();
  }

  setRate(rate: number): void {
    if (this.destroyed) return;
    const valid = HTML_VIDEO_PLAYBACK_RATES.includes(
      rate as (typeof HTML_VIDEO_PLAYBACK_RATES)[number]
    )
      ? rate
      : 1;
    this.desiredRate = valid;
    this.video.playbackRate = valid;
  }

  getRate(): number {
    const r = this.video.playbackRate;
    return Number.isFinite(r) && r > 0 ? r : this.desiredRate;
  }

  onEnded(cb: () => void): () => void {
    this.endedListeners.add(cb);
    return () => this.endedListeners.delete(cb);
  }

  onError(cb: (error: PlayerErrorEvent) => void): () => void {
    this.errorListeners.add(cb);
    return () => this.errorListeners.delete(cb);
  }

  onTimeUpdate(cb: (currentTime: number, duration: number) => void): () => void {
    this.timeUpdateListeners.add(cb);
    return () => this.timeUpdateListeners.delete(cb);
  }

  onStateChange(cb: (state: PlayerLifecycleState) => void): () => void {
    this.stateChangeListeners.add(cb);
    return () => this.stateChangeListeners.delete(cb);
  }

  onRatesChange(cb: (rates: readonly number[]) => void): () => void {
    this.ratesChangeListeners.add(cb);
    return () => this.ratesChangeListeners.delete(cb);
  }

  destroy(): void {
    if (this.destroyed) return;
    const t = this.video.currentTime;
    if (Number.isFinite(t) && t >= 0) {
      this.lastKnownTime = t;
    }
    const d = this.video.duration;
    if (Number.isFinite(d) && d > 0) {
      this.lastKnownDuration = d;
    }
    this.destroyed = true;
    this.clearStallTimer();
    this.unbindEvents();
    this.endedListeners.clear();
    this.errorListeners.clear();
    this.timeUpdateListeners.clear();
    this.stateChangeListeners.clear();
    this.ratesChangeListeners.clear();
  }

  private readonly handleLoadedMetadata = () => {
    this.clearStallTimer();
    if (this.desiredRate !== 1 && this.video.playbackRate !== this.desiredRate) {
      this.video.playbackRate = this.desiredRate;
    }
    this.emitState('ready');
    this.emitTimeUpdate();
  };

  private readonly handlePlay = () => {
    this.emitState('playing');
  };

  private readonly handlePlaying = () => {
    this.clearStallTimer();
    this.emitState('playing');
  };

  private readonly handlePause = () => {
    this.clearStallTimer();
    this.emitState('paused');
    this.emitTimeUpdate();
  };

  private readonly handleTimeUpdate = () => {
    this.clearStallTimer();
    this.emitTimeUpdate();
  };

  private readonly handleWaiting = () => {
    this.emitState('buffering');
  };

  private readonly handleStalled = () => {
    if (this.destroyed || this.video.paused || this.video.ended) {
      return;
    }
    this.emitState('buffering');
    if (this.stallTimer !== null) {
      return;
    }
    this.stallTimer = setTimeout(() => {
      this.stallTimer = null;
      if (!this.destroyed && !this.video.paused && !this.video.ended) {
        this.emitError({
          source: 'UPLOAD',
          message: 'Quá trình tải luồng video bị gián đoạn quá lâu.',
          recoverable: true,
        });
      }
    }, this.stallTimeoutMs);
  };

  private readonly handleEnded = () => {
    this.clearStallTimer();
    const d = this.video.duration;
    const t = this.currentTime;
    // Detect premature ended mid-stream when duration is known and significantly larger than currentTime
    if (Number.isFinite(d) && d > 2 && t < d - 2) {
      this.emitState('error');
      this.emitError({
        source: 'UPLOAD',
        message: 'Luồng phát video bị kết thúc bất thường trước khi hết bài.',
        recoverable: true,
      });
      return;
    }
    this.emitState('ended');
    this.emitTimeUpdate();
    this.endedListeners.forEach((cb) => cb());
  };

  private readonly handleError = () => {
    this.clearStallTimer();
    // Never inspect or infer HTTP status codes from HTMLMediaElement.error
    this.emitState('error');
    this.emitError({
      source: 'UPLOAD',
      message: 'Không thể tiếp tục phát video. Đang kiểm tra và khôi phục phiên phát.',
      recoverable: true,
    });
  };

  private bindEvents(): void {
    this.video.addEventListener('loadedmetadata', this.handleLoadedMetadata);
    this.video.addEventListener('play', this.handlePlay);
    this.video.addEventListener('playing', this.handlePlaying);
    this.video.addEventListener('pause', this.handlePause);
    this.video.addEventListener('timeupdate', this.handleTimeUpdate);
    this.video.addEventListener('waiting', this.handleWaiting);
    this.video.addEventListener('stalled', this.handleStalled);
    this.video.addEventListener('ended', this.handleEnded);
    this.video.addEventListener('error', this.handleError);
  }

  private unbindEvents(): void {
    this.video.removeEventListener('loadedmetadata', this.handleLoadedMetadata);
    this.video.removeEventListener('play', this.handlePlay);
    this.video.removeEventListener('playing', this.handlePlaying);
    this.video.removeEventListener('pause', this.handlePause);
    this.video.removeEventListener('timeupdate', this.handleTimeUpdate);
    this.video.removeEventListener('waiting', this.handleWaiting);
    this.video.removeEventListener('stalled', this.handleStalled);
    this.video.removeEventListener('ended', this.handleEnded);
    this.video.removeEventListener('error', this.handleError);
  }

  private clearStallTimer(): void {
    if (this.stallTimer !== null) {
      clearTimeout(this.stallTimer);
      this.stallTimer = null;
    }
  }

  private emitTimeUpdate(): void {
    const t = this.currentTime;
    const d = this.duration;
    this.timeUpdateListeners.forEach((cb) => cb(t, d));
  }

  private emitState(state: PlayerLifecycleState): void {
    this.stateChangeListeners.forEach((cb) => cb(state));
  }

  private emitError(error: PlayerErrorEvent): void {
    this.errorListeners.forEach((cb) => cb(error));
  }
}
