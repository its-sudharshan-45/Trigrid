import { useAuthStore } from '../../../stores/authStore';

type PlaceholderCard = {
  label: string;
  value: string;
  description: string;
};

const PLACEHOLDER_CARDS: PlaceholderCard[] = [
  {
    label: 'Workflows',
    value: '—',
    description: 'Total workflows will appear here once workflow management is available.',
  },
  {
    label: 'Active workflows',
    value: '—',
    description: 'Activated workflows will be counted here in a later phase.',
  },
  {
    label: 'Executions',
    value: '—',
    description: 'Run history and execution metrics are placeholders for now.',
  },
  {
    label: 'Success rate',
    value: '—',
    description: 'Execution outcomes will be summarised here after the engine is built.',
  },
];

export function DashboardPage() {
  const user = useAuthStore((state) => state.user);
  const firstName = user?.fullName.trim().split(/\s+/)[0] ?? 'there';

  return (
    <div className="space-y-8">
      <header>
        <p className="text-xs font-semibold uppercase tracking-[0.2em] text-cyan-400">Overview</p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-white sm:text-3xl">
          Dashboard
        </h1>
        <p className="mt-2 text-sm text-slate-400">
          Welcome, {firstName}. Your authenticated workspace is ready.
        </p>
      </header>

      <section aria-labelledby="placeholder-heading" className="space-y-4">
        <div className="flex flex-wrap items-baseline justify-between gap-2">
          <h2 id="placeholder-heading" className="text-lg font-semibold text-white">
            Workspace snapshot
          </h2>
          <span className="rounded-full border border-slate-700 px-2.5 py-1 text-xs text-slate-400">
            Placeholder data
          </span>
        </div>
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          {PLACEHOLDER_CARDS.map((card) => (
            <article
              key={card.label}
              className="rounded-2xl border border-slate-800 bg-slate-900/60 p-5"
            >
              <h3 className="text-sm font-medium text-slate-300">{card.label}</h3>
              <p className="mt-3 text-3xl font-semibold text-white">{card.value}</p>
              <p className="mt-2 text-xs leading-relaxed text-slate-400">{card.description}</p>
            </article>
          ))}
        </div>
      </section>

      <section className="rounded-2xl border border-dashed border-slate-700 bg-slate-900/30 p-5 text-sm text-slate-400">
        Workflow creation, execution history, and reporting arrive in later phases. No placeholder
        values on this page are loaded from the API.
      </section>
    </div>
  );
}
