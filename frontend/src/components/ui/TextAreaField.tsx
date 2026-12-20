import { useId } from 'react';
import type { TextareaHTMLAttributes } from 'react';

type TextAreaFieldProps = Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'id'> & {
  label: string;
  id?: string;
  error?: string;
  hint?: string;
};

export function TextAreaField({
  label,
  id,
  error,
  hint,
  className = '',
  ...props
}: TextAreaFieldProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const errorId = `${inputId}-error`;
  const hintId = `${inputId}-hint`;
  const describedBy =
    [error ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;

  const inputClasses = [
    'block w-full rounded-lg border bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100',
    'placeholder:text-slate-600 focus:outline-none focus:ring-2',
    error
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
      <textarea
        id={inputId}
        className={inputClasses}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
        {...props}
      />
      {hint && error === undefined ? (
        <p id={hintId} className="text-xs text-slate-400">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} className="text-sm text-rose-400">
          {error}
        </p>
      ) : null}
    </div>
  );
}
