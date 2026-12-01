import type { ExerciseTrendPoint } from '@/types/listeningExercises';

interface StatsTrendChartProps {
  points: ExerciseTrendPoint[];
}

export function StatsTrendChart({ points }: StatsTrendChartProps) {
  if (points.length === 0) {
    return (
      <p className="text-sm text-ink-muted">
        Chưa có dữ liệu xu hướng điểm số.
      </p>
    );
  }

  const ordered = [...points].sort(
    (a, b) => Date.parse(a.submittedAt) - Date.parse(b.submittedAt),
  );

  const width = 600;
  const height = 180;
  const padX = 28;
  const padY = 20;
  const innerW = width - padX * 2;
  const innerH = height - padY * 2;

  const coords = ordered.map((pt, idx) => {
    const x =
      ordered.length === 1
        ? padX + innerW / 2
        : padX + (idx / (ordered.length - 1)) * innerW;
    const clampedScore = Math.max(0, Math.min(100, pt.scorePercent));
    const y = padY + innerH - (clampedScore / 100) * innerH;
    return { x, y, pt };
  });

  const polylinePoints = coords.map((c) => `${c.x},${c.y}`).join(' ');

  return (
    <div className="space-y-2">
      <svg
        viewBox={`0 0 ${width} ${height}`}
        className="w-full max-w-2xl rounded-md border border-border bg-white p-2"
        role="img"
        aria-label="Biểu đồ xu hướng điểm số theo thời gian tăng dần"
      >
        <line x1={padX} y1={padY} x2={padX} y2={padY + innerH} stroke="#cbd5e1" strokeWidth="1" />
        <line
          x1={padX}
          y1={padY + innerH}
          x2={padX + innerW}
          y2={padY + innerH}
          stroke="#cbd5e1"
          strokeWidth="1"
        />
        {coords.length > 1 && (
          <polyline
            fill="none"
            stroke="#2563eb"
            strokeWidth="2.5"
            points={polylinePoints}
          />
        )}
        {coords.map(({ x, y, pt }) => (
          <g key={pt.attemptId}>
            <circle cx={x} cy={y} r="4" fill="#2563eb" />
            <title>
              {pt.lessonTitle}: {pt.scorePercent}% ({new Date(pt.submittedAt).toLocaleDateString('vi-VN')})
            </title>
          </g>
        ))}
      </svg>
      <p className="text-xs text-ink-muted">
        Trục ngang: thứ tự thời gian tăng dần ({ordered.length} lần làm gần nhất).
      </p>
    </div>
  );
}
