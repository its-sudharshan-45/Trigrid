import { useEffect, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import { getExecution, listExecutionLogs } from '../api/executionApi';
import type { ExecutionDetail, ExecutionLog } from '../api/executionApi';
import { ExecutionStatusBadge, isTerminalExecutionStatus } from '../components/ExecutionStatusBadge';

const POLL_INTERVAL_MS = 3000;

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

function prettyJson(value: unknown): string {
  if (value === undefined || value === null) {
    return '—';
  }
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

export function ExecutionDetailPage() {
  const params = useParams();
  const executionId = params.executionId;
  const [detail, setDetail] = useState<ExecutionDetail | null>(null);
  const [logs, setLogs] = useState<ExecutionLog[]>([]);
  const [levelFilter, setLevelFilter] = useState<ExecutionLog['level'] | 'ALL'>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    if (!executionId) {
      setLoading(false);
      setError('This execution could not be found.');
      return undefined;
    }

    let active = true;
    setLoading(true);
    setError(null);

    getExecution(executionId)
      .then((result) => {
        if (!active) {
          return;
        }
        setDetail(result);
      })
      .catch((requestError: unknown) => {
        if (!active) {
          return;
        }
        setDetail(null);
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
  }, [executionId, reloadKey]);

  useEffect(() => {
    if (!executionId || detail === null) {
      return undefined;
    }
    let active = true;
    listExecutionLogs(executionId, {
      size: 100,
      ...(levelFilter !== 'ALL' ? { level: levelFilter } : {}),
    })
      .then((result) => {
        if (active) {
          setLogs(result.items);
        }
      })
      .catch(() => {
        if (active) {
          setLogs([]);
        }
      });
    return () => {
      active = false;
    };
  }, [executionId, detail?.id, levelFilter]);

  useEffect(() => {
    if (detail === null || isTerminalExecutionStatus(detail.status)) {
      return undefined;
    }
    const timer = window.setInterval(() => {
      setReloadKey((value) => value + 1);
    }, POLL_INTERVAL_MS);
    return () => window.clearInterval(timer);
  }, [detail?.status]);

  function handleLevelChange(event: ChangeEvent<HTMLSelectElement>) {
    setLevelFilter(event.target.value as ExecutionLog['level'] | 'ALL');
  }

  if (loading && detail === null) {
    return <p className="text-sm text-slate-400">Loading execution...</p>;
  }

  if (error !== null || detail === null) {
    return (
      <div className="space-y-4">
        <Link to="/executions" className="text-sm text-cyan-300 hover:text-cyan-200">
          ← Back to executions
        </Link>
        <Alert tone="error">{error ?? 'This execution could not be found.'}</Alert>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div>
        <Link to="/executions" className="text-sm text-cyan-300 hover:text-cyan-200">
          ← Back to executions
        </Link>
        <div className="mt-3 flex flex-wrap items-center gap-3">
          <h1 className="text-xl font-semibold text-white">
            {detail.workflowName ?? 'Execution'}
          </h1>
          <ExecutionStatusBadge status={detail.status} />
          <span className="text-sm text-slate-400">{detail.triggerType}</span>
        </div>
        <dl className="mt-3 grid grid-cols-2 gap-x-6 gap-y-1 text-sm text-slate-400 md:grid-cols-4">
          <div>
            <dt className="text-slate-500">Started</dt>
            <dd>{formatDate(detail.startedAt)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Finished</dt>
            <dd>{formatDate(detail.finishedAt)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Duration</dt>
            <dd>{detail.durationMs !== undefined ? `${detail.durationMs} ms` : '—'}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Workflow version</dt>
            <dd>{detail.workflowVersion ?? '—'}</dd>
          </div>
        </dl>
      </div>

      {detail.status === 'FAILED' ? (
        <Alert tone="error">
          <p className="font-medium">
            Execution failed{detail.errorCode ? `: ${detail.errorCode}` : ''}
            {detail.failedNodeId ? ` at node ${detail.failedNodeId}` : ''}
          </p>
          {detail.errorMessage ? <p className="mt-1 text-sm">{detail.errorMessage}</p> : null}
        </Alert>
      ) : null}

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Trigger payload</h2>
        <pre className="overflow-x-auto rounded-xl border border-slate-800 bg-slate-900/50 p-4 text-xs text-slate-200">
          {prettyJson(detail.triggerPayload)}
        </pre>
      </section>

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Steps</h2>
        {detail.steps.length === 0 ? (
          <p className="text-sm text-slate-400">No steps recorded yet.</p>
        ) : (
          <div className="space-y-3">
            {detail.steps.map((step) => (
              <article
                key={step.nodeId}
                className="rounded-xl border border-slate-800 bg-slate-900/50 p-4"
              >
                <header className="flex flex-wrap items-center gap-2">
                  <h3 className="text-sm font-semibold text-white">
                    {step.nodeName ?? step.nodeId}
                  </h3>
                  <span className="text-xs text-slate-500">{step.nodeId}</span>
                  <span className="text-xs text-slate-500">{step.nodeType}</span>
                  <span
                    className={`ml-auto rounded-full border px-2 py-0.5 text-xs font-semibold ${
                      step.status === 'SUCCESS'
                        ? 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300'
                        : step.status === 'FAILED'
                          ? 'border-rose-500/40 bg-rose-500/10 text-rose-300'
                          : step.status === 'SKIPPED'
                            ? 'border-slate-600 bg-slate-800/80 text-slate-300'
                            : 'border-cyan-500/40 bg-cyan-500/10 text-cyan-300'
                    }`}
                  >
                    {step.status}
                  </span>
                </header>
                {step.errorCode ? (
                  <p className="mt-2 text-sm text-rose-300">
                    {step.errorCode}
                    {step.errorMessage ? ` — ${step.errorMessage}` : ''}
                  </p>
                ) : null}
                <div className="mt-3 grid gap-3 md:grid-cols-2">
                  <div>
                    <p className="mb-1 text-xs font-medium uppercase tracking-wide text-slate-500">
                      Input
                    </p>
                    <pre className="overflow-x-auto rounded-lg bg-slate-950 p-3 text-xs text-slate-300">
                      {prettyJson(step.input)}
                    </pre>
                  </div>
                  <div>
                    <p className="mb-1 text-xs font-medium uppercase tracking-wide text-slate-500">
                      Output
                    </p>
                    <pre className="overflow-x-auto rounded-lg bg-slate-950 p-3 text-xs text-slate-300">
                      {prettyJson(step.output)}
                    </pre>
                  </div>
                </div>
              </article>
            ))}
          </div>
        )}
      </section>

      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-base font-semibold text-white">Logs</h2>
          <div className="flex items-center gap-2">
            <label htmlFor="log-level-filter" className="text-sm text-slate-400">
              Level
            </label>
            <select
              id="log-level-filter"
              value={levelFilter}
              onChange={handleLevelChange}
              className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
            >
              <option value="ALL">All levels</option>
              <option value="DEBUG">Debug</option>
              <option value="INFO">Info</option>
              <option value="WARN">Warn</option>
              <option value="ERROR">Error</option>
            </select>
            <Button variant="secondary" size="sm" onClick={() => setReloadKey((v) => v + 1)}>
              Refresh
            </Button>
          </div>
        </div>
        {logs.length === 0 ? (
          <p className="text-sm text-slate-400">No log lines for the selected level.</p>
        ) : (
          <ol className="space-y-2 rounded-xl border border-slate-800 bg-slate-900/50 p-4">
            {logs.map((log) => (
              <li key={log.id} className="flex flex-wrap gap-x-3 gap-y-0.5 text-sm">
                <span className="font-mono text-xs text-slate-500">{formatDate(log.createdAt)}</span>
                <span className="font-semibold text-slate-200">{log.level}</span>
                {log.stepNodeId ? (
                  <span className="font-mono text-xs text-cyan-300">{log.stepNodeId}</span>
                ) : null}
                <span className="text-slate-300">{log.message}</span>
              </li>
            ))}
          </ol>
        )}
      </section>
    </div>
  );
}
