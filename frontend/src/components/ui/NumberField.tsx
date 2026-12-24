import { useId, useRef, useState } from 'react';
import type { ChangeEvent, FocusEvent, InputHTMLAttributes } from 'react';

type NumberFieldProps = Omit<
  InputHTMLAttributes<HTMLInputElement>,
  'id' | 'type' | 'value' | 'onChange' | 'defaultValue'
> & {
  label: string;
  id?: string;
  value: number | undefined;
  onValueChange: (value: number | undefined) => void;
  error?: string;
  hint?: string;
  integer?: boolean;
};

function formatNumber(value: number | undefined): string {
  return value === undefined ? '' : String(value);
}

export function NumberField({
  label,
  id,
  value,
  onValueChange,
  error,
  hint,
  integer = false,
  onBlur,
  className = '',
  ...props
}: NumberFieldProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const [draft, setDraft] = useState(() => formatNumber(value));
  const [inputError, setInputError] = useState<string | null>(null);
  const previousValueRef = useRef(value);

  if (previousValueRef.current !== value) {
    previousValueRef.current = value;
    const trimmedDraft = draft.trim();
    const parsedDraft = trimmedDraft === '' ? undefined : Number(trimmedDraft);
    if (inputError !== null || parsedDraft !== value) {
      setDraft(formatNumber(value));
      setInputError(null);
    }
  }

  const errorId = `${inputId}-error`;
  const hintId = `${inputId}-hint`;
  const visibleError = error ?? inputError ?? undefined;
  const describedBy =
    [visibleError ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;

  function handleChange(event: ChangeEvent<HTMLInputElement>) {
    const raw = event.target.value;
    setDraft(raw);

    if (raw.trim() === '') {
      setInputError(null);
      onValueChange(undefined);
      return;
    }

    const parsed = Number(raw);
    if (!Number.isFinite(parsed)) {
      setInputError('Enter a valid number.');
      return;
    }

    if (integer && !Number.isInteger(parsed)) {
      setInputError('Enter a whole number.');
      return;
    }

    setInputError(null);
    onValueChange(parsed);
  }

  function handleBlur(event: FocusEvent<HTMLInputElement>) {
    onBlur?.(event);
    if (draft.trim() === '' || inputError !== null) {
      setDraft(formatNumber(value));
      setInputError(null);
    }
  }

  const inputClasses = [
    'block w-full rounded-lg border bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100',
    'placeholder:text-slate-600 focus:outline-none focus:ring-2',
    visibleError
      ? 'border-rose-500 focus:border-rose-400 focus:ring-rose-500/30'
      : 'border-slate-700 focus:border-cyan-400 focus:ring-cyan-500/30',
    className,
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <div className="space-y-1.5">
      <label htmlFor={inputId} className="block text-sm font-medium text-slate-200">
        {label}
      </label>
      <input
        id={inputId}
        type="number"
        className={inputClasses}
        value={draft}
        onChange={handleChange}
        onBlur={handleBlur}
        aria-invalid={visibleError ? true : undefined}
        aria-describedby={describedBy}
        {...props}
      />
      {hint && visibleError === undefined ? (
        <p id={hintId} className="text-xs text-slate-400">
          {hint}
        </p>
      ) : null}
      {visibleError ? (
        <p id={errorId} className="text-sm text-rose-400">
          {visibleError}
        </p>
      ) : null}
    </div>
  );
}
