import {
  PlayerAdapter,
  PlayerErrorEvent,
  PlayerLifecycleState,
} from './PlayerAdapter';
import {
  YoutubeGlobalNamespace,
  YoutubePlayerInstance,
} from './loadYoutubeApi';

const YOUTUBE_POLL_INTERVAL_MS = 250;

const YT_STATE_UNSTARTED = -1;
const YT_STATE_ENDED = 0;
const YT_STATE_PLAYING = 1;
const YT_STATE_PAUSED = 2;
const YT_STATE_BUFFERING = 3;
const YT_STATE_CUED = 5;

export function mapYoutubeErrorMessage(code: number): string {
  switch (code) {
    case 2:
      return 'Link không hợp lệ.';
    case 5:
      return 'Trình duyệt không phát được video này.';
    case 100:
      return 'Video không tồn tại hoặc đã bị đặt riêng tư.';
    case 101:
    case 150:
      return 'Chủ video không cho phép nhúng. Vui lòng mở trên YouTube.';
    case 153:
      return 'Thiếu Referer. Vui lòng kiểm tra cấu hình Referrer-Policy (không dùng no-referrer hay same-origin).';
    default:
      return `Không thể phát video YouTube (mã lỗi ${code}).`;
  }
}

export interface YoutubeAdapterOptions {
  container: HTMLElement;
  yt: YoutubeGlobalNamespace;
  videoId: string;
  initialRate?: number;
  startSeconds?: number;
}

export class YoutubeAdapter implements PlayerAdapter {
  public readonly sourceType = 'YOUTUBE' as const;

  private _availableRates: number[] = [];
  private player: YoutubePlayerInstance | null = null;
  private pollTimer: ReturnType<typeof setInterval> | null = null;
  private desiredRate: number;
  private pendingSeekSeconds: number | null = null;
  private lastKnownTime = 0;
  private lastKnownDuration = 0;
  private ready = false;
  private destroyed = false;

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

  constructor(options: YoutubeAdapterOptions) {
    this.desiredRate =
      options.initialRate && Number.isFinite(options.initialRate) && options.initialRate > 0
        ? options.initialRate
        : 1;
    const mountHost = document.createElement('div');
    mountHost.className = 'w-full h-full';
    options.container.replaceChildren(mountHost);

    const playerVars: {
      origin: string;
      enablejsapi: number;
      autoplay: number;
      playsinline: number;
      rel: number;
      start?: number;
    } = {
      origin: window.location.origin,
      enablejsapi: 1,
      autoplay: 0,
      playsinline: 1,
      rel: 0,
    };

    const startSeconds = Math.floor(options.startSeconds ?? 0);
    if (startSeconds > 0) {
      playerVars.start = startSeconds;
    }

    this.player = new options.yt.Player(mountHost, {
      videoId: options.videoId,
      width: '100%',
      height: '100%',
      host: 'https://www.youtube.com',
      playerVars,
      events: {
        onReady: ({ target }) => {
          if (this.destroyed) return;
          this.player = target;
          this.ready = true;
          this.syncAvailableRates();
          this.reapplyDesiredRate();
          if (this.pendingSeekSeconds !== null) {
            const pendingSeekSeconds = this.pendingSeekSeconds;
            this.pendingSeekSeconds = null;
            const state = target.getPlayerState();
            // YouTube seekTo can start playback unless the player is paused.
            if (state === YT_STATE_UNSTARTED || state === YT_STATE_CUED) {
              target.pauseVideo();
            }
            target.seekTo(pendingSeekSeconds, true);
          }
          this.emitState('ready');
          this.emitTimeUpdate();
        },
        onStateChange: ({ data }) => {
          if (this.destroyed) return;
          this.handlePlayerState(data);
        },
        onError: ({ data }) => {
          if (this.destroyed) return;
          this.stopPolling();
          this.emitState('error');
          this.errorListeners.forEach((cb) =>
            cb({
              source: 'YOUTUBE',
              code: data,
              message: mapYoutubeErrorMessage(data),
              recoverable: false,
            })
          );
        },
        onPlaybackRateChange: () => {
          if (this.destroyed) return;
          this.syncAvailableRates();
        },
      },
    });
  }

  get availableRates(): readonly number[] {
    return this._availableRates;
  }

  get currentTime(): number {
    if (this.destroyed || !this.ready || !this.player) return this.lastKnownTime;
    try {
      const value = this.player.getCurrentTime();
      if (Number.isFinite(value) && value >= 0) {
        this.lastKnownTime = value;
        return value;
      }
      return this.lastKnownTime;
    } catch {
      return this.lastKnownTime;
    }
  }

  get duration(): number {
    if (this.destroyed || !this.ready || !this.player) return this.lastKnownDuration;
    try {
      const value = this.player.getDuration();
      if (Number.isFinite(value) && value > 0) {
        this.lastKnownDuration = value;
        return value;
      }
      return this.lastKnownDuration;
    } catch {
      return this.lastKnownDuration;
    }
  }

  play(): void {
    if (this.destroyed || !this.ready || !this.player) return;
    this.player.playVideo();
  }

  pause(): void {
    if (this.destroyed || !this.ready || !this.player) return;
    this.stopPolling();
    this.player.pauseVideo();
  }

  seek(seconds: number): void {
    const clamped = Math.max(0, Number.isFinite(seconds) ? seconds : 0);
    if (this.destroyed) return;
    if (!this.ready || !this.player) {
      this.pendingSeekSeconds = clamped;
      return;
    }
    this.player.seekTo(clamped, true);
    this.emitTimeUpdate();
  }

  setRate(rate: number): void {
    if (!Number.isFinite(rate) || rate <= 0) return;
    this.desiredRate = rate;
    if (this.destroyed || !this.ready || !this.player) {
      return;
    }
    this.reapplyDesiredRate();
  }

  getRate(): number {
    if (!this.ready || !this.player) {
      return this.desiredRate;
    }
    try {
      const rate = this.player.getPlaybackRate();
      return Number.isFinite(rate) && rate > 0 ? rate : this.desiredRate;
    } catch {
      return this.desiredRate;
    }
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
    if (this.ready && this.player) {
      try {
        const value = this.player.getCurrentTime();
        if (Number.isFinite(value) && value >= 0) {
          this.lastKnownTime = value;
        }
      } catch {
        // Ignore teardown read errors
      }
    }
    this.destroyed = true;
    this.stopPolling();
    try {
      this.player?.destroy();
    } catch {
      // Ignore YT iframe teardown errors
    }
    this.player = null;
    this.endedListeners.clear();
    this.errorListeners.clear();
    this.timeUpdateListeners.clear();
    this.stateChangeListeners.clear();
    this.ratesChangeListeners.clear();
  }

  private handlePlayerState(stateCode: number): void {
    if (stateCode === YT_STATE_CUED) {
      this.syncAvailableRates();
      // YouTube resets playback rate to 1 when cueing/loading a video
      this.reapplyDesiredRate();
      this.emitState('ready');
      this.emitTimeUpdate();
      return;
    }

    if (stateCode === YT_STATE_PLAYING) {
      this.syncAvailableRates();
      this.reapplyDesiredRate();
      this.startPolling();
      this.emitState('playing');
      this.emitTimeUpdate();
      return;
    }

    if (stateCode === YT_STATE_PAUSED) {
      this.stopPolling();
      this.emitState('paused');
      this.emitTimeUpdate();
      return;
    }

    if (stateCode === YT_STATE_BUFFERING) {
      this.emitState('buffering');
      return;
    }

    if (stateCode === YT_STATE_ENDED) {
      this.stopPolling();
      this.emitState('ended');
      this.emitTimeUpdate();
      this.endedListeners.forEach((cb) => cb());
    }
  }

  private syncAvailableRates(): void {
    if (!this.player) return;
    try {
      const raw = this.player.getAvailablePlaybackRates();
      const filtered = Array.isArray(raw)
        ? raw.filter((n) => typeof n === 'number' && Number.isFinite(n) && n > 0)
        : [];
      const changed =
        filtered.length !== this._availableRates.length ||
        filtered.some((value, idx) => value !== this._availableRates[idx]);
      if (changed) {
        this._availableRates = filtered;
        this.ratesChangeListeners.forEach((cb) => cb(this._availableRates));
      }
    } catch {
      // Ignore if YT player is tearing down
    }
  }

  private reapplyDesiredRate(): void {
    if (!this.player || !this.ready) return;
    const rates = this._availableRates;
    if (rates.length > 0 && !rates.includes(this.desiredRate)) {
      return;
    }
    try {
      if (this.player.getPlaybackRate() !== this.desiredRate) {
        this.player.setPlaybackRate(this.desiredRate);
      }
    } catch {
      // Ignore transient YT error
    }
  }

  private startPolling(): void {
    if (this.pollTimer !== null) return;
    this.pollTimer = setInterval(() => {
      if (!this.destroyed) {
        this.emitTimeUpdate();
      }
    }, YOUTUBE_POLL_INTERVAL_MS);
  }

  private stopPolling(): void {
    if (this.pollTimer !== null) {
      clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
  }

  private emitTimeUpdate(): void {
    this.timeUpdateListeners.forEach((cb) => cb(this.currentTime, this.duration));
  }

  private emitState(state: PlayerLifecycleState): void {
    this.stateChangeListeners.forEach((cb) => cb(state));
  }
}
