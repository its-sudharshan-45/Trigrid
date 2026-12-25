import { useEffect, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import { formatDuration, listExecutions } from '../api/executionApi';
import type {
  ExecutionPagination,
  ExecutionStatus,
  ExecutionSummary,
} from '../api/executionApi';
import { ExecutionStatusBadge } from '../components/ExecutionStatusBadge';

const PAGE_SIZE = 20;
const POLL_INTERVAL_MS = 5000;

const STATUS_OPTIONS: { value: ExecutionStatus | 'ALL'; label: string }[] = [
  { value: 'ALL', label: 'All statuses' },
  { value: 'PENDING', label: 'Pending' },
  { value: 'RUNNING', label: 'Running' },
  { value: 'RETRYING', label: 'Retrying' },
  { value: 'SUCCESS', label: 'Success' },
  { value: 'FAILED', label: 'Failed' },
  { value: 'CANCELLED', label: 'Cancelled' },
];

const dateFormatter = new Intl.DateTimeFormat(undefined, {
  dateStyle: 'medium',
  timeStyle: 'short',
});

function formatDate(value?: string): string {
  if (!value) {
    return '—';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : dateFormatter.format(date);
}

export function ExecutionsPage() {
  const [statusFilter, setStatusFilter] = useState<ExecutionStatus | 'ALL'>('ALL');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<ExecutionSummary[]>([]);
  const [pagination, setPagination] = useState<ExecutionPagination | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    listExecutions({
      page,
      size: PAGE_SIZE,
      ...(statusFilter !== 'ALL' ? { status: statusFilter } : {}),
    })
      .then((result) => {
        if (!active) {
          return;
        }
        setItems(result.items);
        setPagination(result.pagination);
      })
      .catch((requestError: unknown) => {
        if (!active) {
          return;
        }
        setItems([]);
        setPagination(null);
        setError(extractApiError(requestError).message);
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [page, statusFilter, reloadKey]);

  useEffect(() => {
    const hasActive = items.some((e) => ['PENDING', 'RUNNING', 'RETRYING'].includes(e.status));
    if (!hasActive && items.length > 0) return undefined;
    const timer = window.setInterval(() => {
      setReloadKey((value) => value + 1);
    }, POLL_INTERVAL_MS);
    return () => window.clearInterval(timer);
  }, [items]);

  function handleStatusChange(event: ChangeEvent<HTMLSelectElement>) {
    setStatusFilter(event.target.value as ExecutionStatus | 'ALL');
    setPage(0);
  }

  const totalPages = pagination?.totalPages ?? 0;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-white">Executions</h1>
          <p className="mt-1 text-sm text-slate-400">
            Monitor workflow runs, inspect steps, and read execution logs.
          </p>
        </div>
        <Button variant="secondary" onClick={() => setReloadKey((value) => value + 1)}>
          Refresh
        </Button>
      </div>

      <div className="flex items-center gap-3">
        <label htmlFor="execution-status-filter" className="text-sm text-slate-300">
          Status
        </label>
        <select
          id="execution-status-filter"
          value={statusFilter}
          onChange={handleStatusChange}
          className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
        >
          {STATUS_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      </div>

      {error !== null ? <Alert tone="error">{error}</Alert> : null}

      {loading && items.length === 0 ? (
        <p className="text-sm text-slate-400">Loading executions...</p>
      ) : items.length === 0 && error === null ? (
        <div className="rounded-xl border border-slate-800 bg-slate-900/50 px-6 py-10 text-center">
          <p className="text-sm font-medium text-white">No executions yet</p>
          <p className="mt-1 text-sm text-slate-400">
            Run a workflow manually or send it a webhook to see runs here.
          </p>
        </div>
      ) : (
        <div className="overflow-x-auto rounded-xl border border-slate-800">
          <table className="w-full min-w-[720px] text-left text-sm">
            <thead className="bg-slate-900 text-slate-400">
              <tr>
                <th className="px-4 py-3 font-medium">Workflow</th>
                <th className="px-4 py-3 font-medium">Status</th>
                <th className="px-4 py-3 font-medium">Trigger</th>
                <th className="px-4 py-3 font-medium">Error</th>
                <th className="px-4 py-3 font-medium">Attempt</th>
                <th className="px-4 py-3 font-medium">Created</th>
                <th className="px-4 py-3 font-medium">Duration</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800 bg-slate-950/60">
              {items.map((execution) => (
                <tr key={execution.id} className="hover:bg-slate-900/70">
                  <td className="px-4 py-3">
                    <Link
                      to={`/executions/${execution.id}`}
                      className="font-medium text-cyan-300 hover:text-cyan-200"
                    >
                      {execution.workflowName ?? execution.workflowId}
                    </Link>
                    {execution.workflowVersion !== undefined ? (
                      <span className="ml-2 text-xs text-slate-500">
                        v{execution.workflowVersion}
                      </span>
                    ) : null}
                  </td>
                  <td className="px-4 py-3">
                    <ExecutionStatusBadge status={execution.status} />
                  </td>
                  <td className="px-4 py-3 text-slate-300">{execution.triggerType}</td>
                  <td className="px-4 py-3 text-rose-300">
                    {execution.errorCode ?? execution.failedNodeId ?? '—'}
                    {execution.failureKind ? (
                      <span className="block text-xs text-slate-500">{execution.failureKind}</span>
                    ) : null}
                  </td>
                  <td className="px-4 py-3 text-slate-300">
                    {execution.currentAttempt !== undefined
                      ? `${execution.currentAttempt}${execution.maxAttempts ? ` / ${execution.maxAttempts}` : ''}`
                      : '—'}
                    {execution.nextRetryAt ? (
                      <span className="block text-xs text-slate-500">next {formatDate(execution.nextRetryAt)}</span>
                    ) : null}
                  </td>
                  <td className="px-4 py-3 text-slate-300">{formatDate(execution.createdAt)}</td>
                  <td className="px-4 py-3 text-slate-300">{formatDuration(execution.durationMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {pagination !== null && totalPages > 1 ? (
        <div className="flex items-center gap-3">
          <Button
            variant="secondary"
            size="sm"
            disabled={page <= 0}
            onClick={() => setPage((value) => Math.max(0, value - 1))}
          >
            Previous
          </Button>
          <span className="text-sm text-slate-400">
            Page {pagination.page + 1} of {pagination.totalPages}
          </span>
          <Button
            variant="secondary"
            size="sm"
            disabled={page >= totalPages - 1}
            onClick={() => setPage((value) => value + 1)}
          >
            Next
          </Button>
        </div>
      ) : null}
    </div>
  );
}
