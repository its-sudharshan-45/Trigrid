import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { extractApiError } from '../../../lib/apiErrors';
import { useAuthStore } from '../../../stores/authStore';
import { formatDuration, getReliabilityStats, listFailedExecutions } from '../../executions/api/executionApi';
import type { ExecutionSummary, ReliabilityStats } from '../../executions/api/executionApi';

export function DashboardPage() {
  const user = useAuthStore((state) => state.user);
  const firstName = user?.fullName.trim().split(/\s+/)[0] ?? 'there';
  const [stats, setStats] = useState<ReliabilityStats | null>(null);
  const [failed, setFailed] = useState<ExecutionSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    Promise.all([getReliabilityStats(), listFailedExecutions({ page: 0, size: 5 })])
      .then(([s, f]) => {
        if (!active) return;
        setStats(s);
        setFailed(f.items);
      })
      .catch((e: unknown) => active && setError(extractApiError(e).message))
      .finally(() => active && setLoading(false));
    return () => { active = false; };
  }, []);

  const cards: { label: string; value: string; description: string }[] = stats
    ? [
        { label: 'Executions', value: String(stats.totalExecutions), description: `${stats.running} running · ${stats.retrying} retrying · ${stats.pending} pending` },
        { label: 'Success rate', value: `${Math.round(stats.successRate * 100)}%`, description: `${stats.succeeded} succeeded · avg duration ${formatDuration(stats.avgDurationMs)}` },
        { label: 'Failed (dead-letter)', value: String(stats.failed), description: `${stats.retryableFailures} retryable · ${stats.nonRetryableFailures} non-retryable · ${stats.timeoutFailures} timeouts` },
        { label: 'Recovered', value: String(stats.recoveredExecutions), description: `${stats.cancelled} cancelled executions` },
      ]
    : [];

  return (
    <div className="space-y-8">
      <header>
        <p className="text-xs font-semibold uppercase tracking-[0.2em] text-cyan-400">Overview</p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-white sm:text-3xl">Dashboard</h1>
        <p className="mt-2 text-sm text-slate-400">Welcome, {firstName}. Execution reliability at a glance.</p>
      </header>

      {error ? <Alert tone="error">{error}</Alert> : null}

      <section className="space-y-4">
        <h2 className="text-lg font-semibold text-white">Execution reliability</h2>
        {loading && !stats ? (
          <p className="text-sm text-slate-400">Loading reliability statistics…</p>
        ) : !stats ? (
          <p className="text-sm text-slate-400">No reliability data available.</p>
        ) : (
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            {cards.map((card) => (
              <article key={card.label} className="rounded-2xl border border-slate-800 bg-slate-900/60 p-5">
                <h3 className="text-sm font-medium text-slate-300">{card.label}</h3>
                <p className="mt-3 text-3xl font-semibold text-white">{card.value}</p>
                <p className="mt-2 text-xs leading-relaxed text-slate-400">{card.description}</p>
              </article>
            ))}
          </div>
        )}
      </section>

      <section className="space-y-3">
        <div className="flex items-baseline justify-between">
          <h2 className="text-lg font-semibold text-white">Recently failed executions</h2>
          <Link to="/executions" className="text-sm text-cyan-300 hover:text-cyan-200">View all executions</Link>
        </div>
        {failed.length === 0 ? (
          <p className="text-sm text-slate-400">{loading ? 'Loading…' : 'No failed executions recorded.'}</p>
        ) : (
          <ul className="space-y-2 rounded-xl border border-slate-800 bg-slate-900/50 p-4 text-sm">
            {failed.map((e) => (
              <li key={e.id} className="flex flex-wrap gap-x-3">
                <Link to={`/executions/${e.id}`} className="font-mono text-xs text-cyan-300 hover:text-cyan-200">{e.id.slice(0, 8)}…</Link>
                <span className="text-rose-300">{e.errorCode ?? 'FAILED'}</span>
                {e.failureKind ? <span className="text-slate-400">{e.failureKind}</span> : null}
                <span className="text-slate-500">attempt {e.currentAttempt ?? 1}{e.maxAttempts ? `/${e.maxAttempts}` : ''}</span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
