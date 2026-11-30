export type PlayerSourceType = 'UPLOAD' | 'YOUTUBE';

export type PlayerLifecycleState =
  | 'idle'
  | 'loading'
  | 'ready'
  | 'playing'
  | 'paused'
  | 'buffering'
  | 'ended'
  | 'error';

export interface PlayerErrorEvent {
  source: PlayerSourceType;
  code?: number;
  message: string;
  recoverable: boolean;
}

export interface PlayerAdapter {
  readonly sourceType: PlayerSourceType;
  readonly currentTime: number;
  readonly duration: number;
  readonly availableRates: readonly number[];
  play(): Promise<void> | void;
  pause(): void;
  seek(seconds: number): void;
  setRate(rate: number): void;
  getRate(): number;
  onEnded(cb: () => void): () => void;
  onError(cb: (error: PlayerErrorEvent) => void): () => void;
  onTimeUpdate(cb: (currentTime: number, duration: number) => void): () => void;
  onStateChange(cb: (state: PlayerLifecycleState) => void): () => void;
  onRatesChange(cb: (rates: readonly number[]) => void): () => void;
  destroy(): void;
}
