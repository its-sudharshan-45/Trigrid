import type { ReactNode } from 'react';

type ConfigSectionProps = {
  title: string;
  description?: string;
  children: ReactNode;
};

export function ConfigSection({ title, description, children }: ConfigSectionProps) {
  return (
    <section className="space-y-3">
      <div>
        <h3 className="text-[11px] font-semibold uppercase tracking-[0.18em] text-slate-500">
          {title}
        </h3>
        {description ? (
          <p className="mt-1 text-xs leading-relaxed text-slate-400">{description}</p>
        ) : null}
      </div>
      <div className="space-y-3.5">{children}</div>
    </section>
  );
}
