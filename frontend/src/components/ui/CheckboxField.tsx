import { useId } from 'react';
import type { InputHTMLAttributes } from 'react';

type CheckboxFieldProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'id' | 'type'> & {
  label: string;
  id?: string;
  error?: string;
  hint?: string;
};

export function CheckboxField({
  label,
  id,
  error,
  hint,
  className = '',
  ...props
}: CheckboxFieldProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const errorId = `${inputId}-error`;
  const hintId = `${inputId}-hint`;
  const describedBy =
    [error ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;

  const inputClasses = [
    'mt-0.5 h-4 w-4 shrink-0 rounded border-slate-600 bg-slate-950 text-cyan-500',
    'accent-cyan-500 focus:outline-none focus:ring-2 focus:ring-cyan-500/30',
    error ? 'border-rose-500' : '',
    className,
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <div className="space-y-1.5">
      <label
        htmlFor={inputId}
        className="flex cursor-pointer items-start gap-2.5 text-sm font-medium text-slate-200"
      >
        <input
          id={inputId}
          type="checkbox"
          className={inputClasses}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
          {...props}
        />
        <span>{label}</span>
      </label>
      {hint && error === undefined ? (
        <p id={hintId} className="pl-6 text-xs text-slate-400">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} className="pl-6 text-sm text-rose-400">
          {error}
        </p>
      ) : null}
    </div>
  );
}
