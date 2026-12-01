import type { ExerciseChoice, ExercisePromptQuestion } from '@/types/listeningExercises';

interface AttemptQuestionCardProps {
  question: ExercisePromptQuestion;
  selectedChoice: ExerciseChoice | null;
  onSelect: (position: number, choice: ExerciseChoice | null) => void;
  disabled?: boolean;
}

const CHOICE_KEYS: ExerciseChoice[] = ['A', 'B', 'C', 'D'];

export function AttemptQuestionCard({
  question,
  selectedChoice,
  onSelect,
  disabled = false,
}: AttemptQuestionCardProps) {
  const availableChoices = CHOICE_KEYS.filter(
    (key) => typeof question.options[key] === 'string' && question.options[key]!.length > 0,
  );

  return (
    <fieldset
      className="rounded-lg border-2 border-border bg-card p-4 shadow-brutal-sm"
      disabled={disabled}
    >
      <legend className="sr-only">Câu hỏi {question.position}</legend>
      <div className="flex items-start justify-between gap-3">
        <h2 className="text-base font-bold text-ink">
          Câu {question.position}: {question.prompt}
        </h2>
        {selectedChoice === null ? (
          <span className="shrink-0 rounded border border-amber-500 bg-amber-50 px-2 py-0.5 text-xs font-semibold text-amber-800">
            Chưa trả lời
          </span>
        ) : (
          <button
            type="button"
            onClick={() => onSelect(question.position, null)}
            className="shrink-0 text-xs font-semibold text-ink-muted underline hover:text-ink"
          >
            Bỏ chọn
          </button>
        )}
      </div>

      <div className="mt-3 space-y-2">
        {availableChoices.map((key) => {
          const inputId = `q-${question.position}-choice-${key}`;
          const checked = selectedChoice === key;
          return (
            <label
              key={key}
              htmlFor={inputId}
              className={`flex cursor-pointer items-center gap-3 rounded-md border-2 p-2.5 text-sm transition-colors ${
                checked
                  ? 'border-primary bg-primary/10 font-semibold'
                  : 'border-border bg-background hover:bg-slate-50'
              }`}
            >
              <input
                id={inputId}
                type="radio"
                name={`question-${question.position}`}
                value={key}
                checked={checked}
                onChange={() => onSelect(question.position, key)}
                className="h-4 w-4 accent-primary"
              />
              <span>
                <span className="font-bold">{key}.</span> {question.options[key]}
              </span>
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}
