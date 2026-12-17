import { useState, useEffect } from 'react';
import { AlertTriangle } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { useProtectedMediaUrl } from '@/hooks/useProtectedMediaUrl';
import { evictProtectedMediaEntry } from '@/lib/protected-media';
import { useAuth } from '@/features/auth/AuthContext';

function useSafeAuthUserKey(): string | null {
  try {
    return useAuth()?.user?.userId ?? null;
  } catch {
    return null;
  }
}

export function shouldUseProtectedMedia(
  src: string | null | undefined,
  mediaAccess?: 'PUBLIC' | 'AUTH' | null
): boolean {
  if (!src) return false;
  if (mediaAccess === 'PUBLIC') return false;
  if (mediaAccess === 'AUTH') return true;
  return (
    src.startsWith('/ms/v1/attempts/') ||
    src.startsWith('/ms/v1/contents/quizzes/') ||
    src.startsWith('/ms/v1/contents/media/uploads/')
  );
}

interface ProtectedAudioProps {
  src: string;
  mediaAccess?: 'PUBLIC' | 'AUTH' | null;
  userKey?: string | null;
  scopeKey?: string | null;
  preload?: 'none' | 'metadata' | 'auto';
  className?: string;
  lazy?: boolean;
}

export function ProtectedAudio({
  src,
  mediaAccess,
  userKey: propUserKey,
  scopeKey,
  preload = 'metadata',
  className = 'w-full h-9',
  lazy = false,
}: ProtectedAudioProps) {
  const authUserKey = useSafeAuthUserKey();
  const effectiveUserKey = propUserKey !== undefined ? propUserKey : authUserKey;
  const isProtected = shouldUseProtectedMedia(src, mediaAccess);
  const [elementError, setElementError] = useState(false);
  const [activated, setActivated] = useState(false);

  useEffect(() => {
    setElementError(false);
    setActivated(false);
  }, [src]);

  const shouldFetch = isProtected && (!lazy || activated);

  const media = useProtectedMediaUrl(isProtected && lazy && !activated ? null : src, {
    userKey: effectiveUserKey,
    enabled: shouldFetch,
    scopeKey,
    errorMessage: 'Không tải được âm thanh.',
  });

  if (isProtected && lazy && !activated) {
    return (
      <Button
        type="button"
        variant="outline"
        size="sm"
        onClick={() => setActivated(true)}
      >
        Tải &amp; nghe âm thanh
      </Button>
    );
  }

  const handleRetry = () => {
    setElementError(false);
    evictProtectedMediaEntry(effectiveUserKey, src);
    media.retry();
  };

  if (elementError || media.status === 'error') {
    return (
      <div className="flex items-center justify-between gap-2 p-2.5 rounded-sm bg-destructive/20 border border-border text-xs font-medium text-destructive-foreground">
        <span className="flex items-center gap-1.5">
          <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
          <span>{media.error || 'Không tải được âm thanh.'}</span>
        </span>
        {isProtected && (
          <Button type="button" variant="outline" size="sm" onClick={handleRetry}>
            Thử lại
          </Button>
        )}
      </div>
    );
  }

  if (media.status === 'loading' || !media.url) {
    return (
      <div className="p-2 rounded-sm bg-surface border border-border text-xs text-ink-muted">
        Đang tải âm thanh...
      </div>
    );
  }

  return (
    <audio
      controls
      preload={preload}
      src={media.url}
      onError={() => setElementError(true)}
      className={className}
    >
      Trình duyệt của bạn không hỗ trợ phát âm thanh.
    </audio>
  );
}

interface ProtectedImageProps {
  src: string;
  alt: string;
  mediaAccess?: 'PUBLIC' | 'AUTH' | null;
  userKey?: string | null;
  scopeKey?: string | null;
  className?: string;
  lazy?: boolean;
}

export function ProtectedImage({
  src,
  alt,
  mediaAccess,
  userKey: propUserKey,
  scopeKey,
  className = 'max-h-64 object-contain',
  lazy = false,
}: ProtectedImageProps) {
  const authUserKey = useSafeAuthUserKey();
  const effectiveUserKey = propUserKey !== undefined ? propUserKey : authUserKey;
  const isProtected = shouldUseProtectedMedia(src, mediaAccess);
  const [elementError, setElementError] = useState(false);
  const [activated, setActivated] = useState(false);

  useEffect(() => {
    setElementError(false);
    setActivated(false);
  }, [src]);

  const shouldFetch = isProtected && (!lazy || activated);

  const media = useProtectedMediaUrl(isProtected && lazy && !activated ? null : src, {
    userKey: effectiveUserKey,
    enabled: shouldFetch,
    scopeKey,
    errorMessage: 'Không tải được hình ảnh.',
  });

  if (isProtected && lazy && !activated) {
    return (
      <Button
        type="button"
        variant="outline"
        size="sm"
        onClick={() => setActivated(true)}
      >
        Tải &amp; xem hình ảnh
      </Button>
    );
  }

  const handleRetry = () => {
    setElementError(false);
    evictProtectedMediaEntry(effectiveUserKey, src);
    media.retry();
  };

  if (elementError || media.status === 'error') {
    return (
      <div className="flex items-center justify-between gap-2 p-3 rounded-sm bg-surface border border-dashed border-border text-xs font-medium text-ink-muted">
        <span className="flex items-center gap-1.5">
          <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
          <span>{media.error || 'Không tải được hình ảnh.'}</span>
        </span>
        {isProtected && (
          <Button type="button" variant="outline" size="sm" onClick={handleRetry}>
            Thử lại
          </Button>
        )}
      </div>
    );
  }

  if (media.status === 'loading' || !media.url) {
    return (
      <div className="p-3 rounded-sm bg-surface border border-border text-xs text-ink-muted text-center">
        Đang tải hình ảnh...
      </div>
    );
  }

  return (
    <img
      src={media.url}
      alt={alt}
      onError={() => setElementError(true)}
      className={className}
    />
  );
}
