import type { ReactNode } from 'react';

type AlertTone = 'error' | 'success' | 'info';

type AlertProps = {
  tone?: AlertTone;
  children: ReactNode;
};

const TONE_CLASSES: Record<AlertTone, string> = {
  error: 'border-rose-500/40 bg-rose-500/10 text-rose-200',
  success: 'border-emerald-500/40 bg-emerald-500/10 text-emerald-200',
  info: 'border-cyan-500/40 bg-cyan-500/10 text-cyan-100',
};

export function Alert({ tone = 'info', children }: AlertProps) {
  return (
    <div
      role={tone === 'error' ? 'alert' : 'status'}
      className={`rounded-lg border px-4 py-3 text-sm ${TONE_CLASSES[tone]}`}
    >
      {children}
    </div>
  );
}
