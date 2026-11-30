import { Repeat, RotateCcw, RotateCw, Trash2 } from 'lucide-react';
import { Button } from '@/components/atoms/Button';
import { Badge } from '@/components/atoms/Badge';
import { formatTimeSeconds } from './format';

export interface LoopState {
  startSec: number | null;
  endSec: number | null;
  enabled: boolean;
}

export interface LoopControlsProps {
  currentTime: number;
  loop: LoopState;
  onSetStart: (seconds: number) => void;
  onSetEnd: (seconds: number) => void;
  onToggleEnabled: () => void;
  onClear: () => void;
  onSeekRelative?: (deltaSeconds: number) => void;
  disabled?: boolean;
}

export function LoopControls({
  currentTime,
  loop,
  onSetStart,
  onSetEnd,
  onToggleEnabled,
  onClear,
  onSeekRelative,
  disabled = false,
}: LoopControlsProps) {
  const canEnable =
    loop.startSec !== null &&
    loop.endSec !== null &&
    loop.endSec > loop.startSec;

  return (
    <div
      className="flex flex-wrap items-center justify-between gap-3 rounded-lg border-[1.5px] border-border bg-surface p-3.5 shadow-brutal-sm"
      role="region"
      aria-label="Điều khiển tua và lặp đoạn A-B"
    >
      <div className="flex flex-wrap items-center gap-2">
        {onSeekRelative && (
          <>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={disabled}
              onClick={() => onSeekRelative(-10)}
              aria-label="Tua lùi 10 giây"
            >
              <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
              -10s
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={disabled}
              onClick={() => onSeekRelative(10)}
              aria-label="Tua tới 10 giây"
            >
              <RotateCw className="h-3.5 w-3.5" aria-hidden="true" />
              +10s
            </Button>
          </>
        )}

        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={disabled}
          onClick={() => onSetStart(currentTime)}
          aria-label="Đặt điểm lặp A tại thời điểm hiện tại"
        >
          Đặt điểm A {loop.startSec !== null ? `(${formatTimeSeconds(loop.startSec)})` : ''}
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={disabled}
          onClick={() => onSetEnd(currentTime)}
          aria-label="Đặt điểm lặp B tại thời điểm hiện tại"
        >
          Đặt điểm B {loop.endSec !== null ? `(${formatTimeSeconds(loop.endSec)})` : ''}
        </Button>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        {loop.enabled && canEnable && (
          <Badge variant="success" className="font-mono">
            Đang lặp {formatTimeSeconds(loop.startSec!)}–{formatTimeSeconds(loop.endSec!)}
          </Badge>
        )}

        <Button
          type="button"
          variant={loop.enabled ? 'primary' : 'outline'}
          size="sm"
          disabled={disabled || !canEnable}
          onClick={onToggleEnabled}
          aria-pressed={loop.enabled}
          aria-label={loop.enabled ? 'Tắt lặp A-B' : 'Bật lặp A-B'}
        >
          <Repeat className="h-3.5 w-3.5" aria-hidden="true" />
          {loop.enabled ? 'Đang lặp A-B' : 'Bật lặp A-B'}
        </Button>

        {(loop.startSec !== null || loop.endSec !== null) && (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            disabled={disabled}
            onClick={onClear}
            aria-label="Xóa điểm lặp A-B"
          >
            <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
            Xóa A-B
          </Button>
        )}
      </div>
    </div>
  );
}
