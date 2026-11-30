import { Select } from '@/components/atoms/Select';

export interface RateSelectProps {
  rates: readonly number[];
  value: number;
  onChange: (rate: number) => void;
  disabled?: boolean;
  className?: string;
}

export function RateSelect({
  rates,
  value,
  onChange,
  disabled = false,
  className,
}: RateSelectProps) {
  if (rates.length === 0) {
    return (
      <div className={className}>
        <Select
          aria-label="Tốc độ phát"
          disabled
          value=""
          options={[{ value: '', label: 'Đang tải tốc độ...' }]}
        />
      </div>
    );
  }

  const normalizedValue = rates.includes(value)
    ? value
    : rates.includes(1)
      ? 1
      : rates[0];

  return (
    <div className={className}>
      <Select
        aria-label="Tốc độ phát"
        disabled={disabled}
        value={String(normalizedValue)}
        onChange={(event) => {
          const parsed = Number(event.target.value);
          if (Number.isFinite(parsed) && parsed > 0) {
            onChange(parsed);
          }
        }}
        options={rates.map((rate) => ({
          value: String(rate),
          label: `${rate}x`,
        }))}
      />
    </div>
  );
}
