export interface Mp4PreflightResult {
  playable: boolean;
  durationMs?: number;
  reason?: string;
}

const DEFAULT_PREFLIGHT_TIMEOUT_MS = 10_000;

function mapMediaErrorReason(code?: number): string {
  switch (code) {
    case 1:
      return 'MEDIA_ERR_ABORTED';
    case 2:
      return 'MEDIA_ERR_NETWORK';
    case 3:
      return 'MEDIA_ERR_DECODE';
    case 4:
      return 'MEDIA_ERR_SRC_NOT_SUPPORTED';
    default:
      return 'PLAYBACK_ERROR';
  }
}

/**
 * Performs an experience-only client-side playability preflight check using a detached
 * `<video>` element. Always revokes the created object URL and never acts as a security boundary.
 */
export function preflightMp4(
  file: File,
  timeoutMs: number = DEFAULT_PREFLIGHT_TIMEOUT_MS
): Promise<Mp4PreflightResult> {
  if (
    typeof document === 'undefined' ||
    typeof URL === 'undefined' ||
    typeof URL.createObjectURL !== 'function'
  ) {
    return Promise.resolve({
      playable: false,
      reason: 'BROWSER_UNSUPPORTED',
    });
  }

  const video = document.createElement('video');
  video.preload = 'metadata';
  video.muted = true;

  let objectUrl: string;
  try {
    objectUrl = URL.createObjectURL(file);
  } catch {
    return Promise.resolve({
      playable: false,
      reason: 'OBJECT_URL_FAILED',
    });
  }

  return new Promise<Mp4PreflightResult>((resolve) => {
    let settled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;

    const cleanup = () => {
      if (timer !== undefined) {
        clearTimeout(timer);
        timer = undefined;
      }
      video.removeEventListener('loadedmetadata', onLoadedMetadata);
      video.removeEventListener('error', onError);
      try {
        video.removeAttribute('src');
        if (typeof video.load === 'function') {
          video.load();
        }
      } catch {
        // Ignore jsdom or browser cleanup quirks
      }
      try {
        URL.revokeObjectURL(objectUrl);
      } catch {
        // Ignore revoke failure
      }
    };

    const finish = (result: Mp4PreflightResult) => {
      if (settled) {
        return;
      }
      settled = true;
      cleanup();
      resolve(result);
    };

    const onLoadedMetadata = () => {
      const durationMs =
        Number.isFinite(video.duration) && video.duration > 0
          ? Math.round(video.duration * 1000)
          : undefined;
      finish(
        durationMs !== undefined
          ? { playable: true, durationMs }
          : { playable: true }
      );
    };

    const onError = () => {
      finish({
        playable: false,
        reason: mapMediaErrorReason(video.error?.code),
      });
    };

    video.addEventListener('loadedmetadata', onLoadedMetadata);
    video.addEventListener('error', onError);

    timer = setTimeout(() => {
      finish({
        playable: false,
        reason: 'TIMEOUT',
      });
    }, timeoutMs);

    try {
      video.src = objectUrl;
    } catch {
      finish({
        playable: false,
        reason: 'SRC_ASSIGN_FAILED',
      });
    }
  });
}
