export const YOUTUBE_IFRAME_API_URL = 'https://www.youtube.com/iframe_api';

export interface YoutubePlayerInstance {
  playVideo(): void;
  pauseVideo(): void;
  seekTo(seconds: number, allowSeekAhead?: boolean): void;
  getCurrentTime(): number;
  getDuration(): number;
  getPlaybackRate(): number;
  setPlaybackRate(suggestedRate: number): void;
  getAvailablePlaybackRates(): number[];
  getPlayerState(): number;
  cueVideoById?(videoId: string, startSeconds?: number): void;
  destroy(): void;
}

export interface YoutubePlayerOptions {
  videoId: string;
  width?: string | number;
  height?: string | number;
  host?: string;
  playerVars?: {
    origin?: string;
    enablejsapi?: number;
    autoplay?: number;
    playsinline?: number;
    rel?: number;
    start?: number;
  };
  events?: {
    onReady?: (event: { target: YoutubePlayerInstance }) => void;
    onStateChange?: (event: { target: YoutubePlayerInstance; data: number }) => void;
    onError?: (event: { target: YoutubePlayerInstance; data: number }) => void;
    onPlaybackRateChange?: (event: {
      target: YoutubePlayerInstance;
      data: number;
    }) => void;
  };
}

export interface YoutubeGlobalNamespace {
  Player: new (
    element: HTMLElement | string,
    options: YoutubePlayerOptions
  ) => YoutubePlayerInstance;
  PlayerState?: {
    UNSTARTED?: number;
    ENDED?: number;
    PLAYING?: number;
    PAUSED?: number;
    BUFFERING?: number;
    CUED?: number;
  };
}

declare global {
  interface Window {
    YT?: YoutubeGlobalNamespace;
    onYouTubeIframeAPIReady?: () => void;
  }
}

let pendingLoad: Promise<YoutubeGlobalNamespace> | null = null;

/**
 * Lazily injects `https://www.youtube.com/iframe_api` only when an embeddable
 * YouTube lesson is opened. Never modifies referrer policy.
 */
export function loadYoutubeIframeApi(): Promise<YoutubeGlobalNamespace> {
  if (typeof window === 'undefined' || typeof document === 'undefined') {
    return Promise.reject(new Error('Trình duyệt không hỗ trợ tải YouTube Player API.'));
  }

  if (window.YT?.Player) {
    return Promise.resolve(window.YT);
  }

  if (pendingLoad) {
    return pendingLoad;
  }

  pendingLoad = new Promise<YoutubeGlobalNamespace>((resolve, reject) => {
    const previousReady = window.onYouTubeIframeAPIReady;

    const finishSuccess = () => {
      if (window.YT?.Player) {
        resolve(window.YT);
      } else {
        pendingLoad = null;
        reject(new Error('Không thể khởi tạo YouTube IFrame API.'));
      }
    };

    window.onYouTubeIframeAPIReady = () => {
      try {
        previousReady?.();
      } finally {
        finishSuccess();
      }
    };

    const existingScript = document.querySelector<HTMLScriptElement>(
      `script[src="${YOUTUBE_IFRAME_API_URL}"]`
    );

    if (existingScript) {
      if (window.YT?.Player) {
        finishSuccess();
        return;
      }
      existingScript.addEventListener('error', () => {
        pendingLoad = null;
        reject(new Error('Không thể tải thư viện YouTube IFrame API.'));
      });
      return;
    }

    const script = document.createElement('script');
    script.src = YOUTUBE_IFRAME_API_URL;
    script.async = true;
    script.onerror = () => {
      pendingLoad = null;
      reject(new Error('Không thể tải thư viện YouTube IFrame API.'));
    };

    (document.head || document.body).appendChild(script);
  });

  return pendingLoad;
}

export function resetYoutubeApiLoaderForTests(): void {
  pendingLoad = null;
}
