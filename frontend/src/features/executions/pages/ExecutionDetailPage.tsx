import { useEffect, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import {
  cancelExecution,
  formatDuration,
  getExecution,
  listExecutionAttempts,
  listExecutionLogs,
  listExecutionRetries,
  retryExecution,
} from '../api/executionApi';
import { explainExecution } from '../../ai/api/aiApi';
import type { AiDebugExplanation } from '../../ai/api/aiApi';
import type { ExecutionAttempt, ExecutionDetail, ExecutionLog, StepAttempt } from '../api/executionApi';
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
  const navigate = useNavigate();
  const executionId = params.executionId;
  const [detail, setDetail] = useState<ExecutionDetail | null>(null);
  const [attempts, setAttempts] = useState<ExecutionAttempt[]>([]);
  const [stepAttempts, setStepAttempts] = useState<StepAttempt[]>([]);
  const [actionError, setActionError] = useState<string | null>(null);
  const [aiExplanation, setAiExplanation] = useState<AiDebugExplanation | null>(null);
  const [aiExplaining, setAiExplaining] = useState(false);
  const [aiError, setAiError] = useState<string | null>(null);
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
    if (!executionId) return undefined;
    let active = true;
    listExecutionAttempts(executionId).then((r) => active && setAttempts(r)).catch(() => active && setAttempts([]));
    listExecutionRetries(executionId).then((r) => active && setStepAttempts(r)).catch(() => active && setStepAttempts([]));
    return () => { active = false; };
  }, [executionId, detail?.id, detail?.status, reloadKey]);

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

  async function handleExplain() {
    if (!executionId || aiExplaining) return;
    setAiExplaining(true);
    setAiError(null);
    try {
      setAiExplanation(await explainExecution(executionId));
    } catch (requestError: unknown) {
      setAiError(extractApiError(requestError).message);
    } finally {
      setAiExplaining(false);
    }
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
            <dd>{formatDuration(detail.durationMs)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Workflow version</dt>
            <dd>{detail.workflowVersion ?? '—'}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Attempt</dt>
            <dd>
              {detail.currentAttempt ?? 1}
              {detail.maxAttempts ? ` / ${detail.maxAttempts}` : ''}
            </dd>
          </div>
          <div>
            <dt className="text-slate-500">Next retry</dt>
            <dd>{formatDate(detail.nextRetryAt)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Failure kind</dt>
            <dd>{detail.failureKind ?? '—'}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Recoveries</dt>
            <dd>{detail.recoveryCount ?? 0}</dd>
          </div>
          {detail.parentExecutionId ? (
            <div>
              <dt className="text-slate-500">Parent execution</dt>
              <dd>
                <Link to={`/executions/${detail.parentExecutionId}`} className="text-cyan-300 hover:text-cyan-200">
                  {detail.parentExecutionId.slice(0, 8)}…
                </Link>
                {detail.parentNodeId ? <span> via {detail.parentNodeId}</span> : null}
                {detail.depth !== undefined ? <span> · depth {detail.depth}</span> : null}
              </dd>
            </div>
          ) : null}
          {detail.retryOfExecutionId ? (
            <div>
              <dt className="text-slate-500">Retry of</dt>
              <dd>
                <Link to={`/executions/${detail.retryOfExecutionId}`} className="text-cyan-300 hover:text-cyan-200">
                  {detail.retryOfExecutionId.slice(0, 8)}…
                </Link>
              </dd>
            </div>
          ) : null}
          {detail.cancelRequestedAt ? (
            <div>
              <dt className="text-slate-500">Cancellation requested</dt>
              <dd>{formatDate(detail.cancelRequestedAt)}</dd>
            </div>
          ) : null}
        </dl>
        {actionError ? <Alert tone="error">{actionError}</Alert> : null}
        <div className="mt-3 flex gap-2">
          {!isTerminalExecutionStatus(detail.status) ? (
            <Button
              variant="secondary" size="sm"
              onClick={() => { setActionError(null); cancelExecution(detail.id).then(() => setReloadKey((v) => v + 1)).catch((e: unknown) => setActionError(extractApiError(e).message)); }}
            >
              Cancel execution
            </Button>
          ) : null}
          {detail.status === 'FAILED' ? (
            <Button
              variant="secondary" size="sm"
              onClick={() => { setActionError(null); retryExecution(detail.id).then((r) => navigate(`/executions/${r.executionId}`)).catch((e: unknown) => setActionError(extractApiError(e).message)); }}
            >
              Retry execution
            </Button>
          ) : null}
        </div>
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

      {detail.status === 'FAILED' ? (
        <section className="space-y-3 rounded-2xl border border-slate-800 bg-slate-900/50 p-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-base font-semibold text-white">AI explanation</h2>
              <p className="mt-1 text-sm text-slate-400">
                Explains this failure from sanitized logs and error metadata. Nothing is changed
                or rerun automatically.
              </p>
            </div>
            <Button variant="secondary" size="sm" onClick={() => void handleExplain()} disabled={aiExplaining}>
              {aiExplaining ? 'Explaining…' : aiExplanation === null ? 'Explain with AI' : 'Re-explain with AI'}
            </Button>
          </div>
          {aiError !== null ? <Alert tone="error">{aiError}</Alert> : null}
          {aiExplanation !== null ? (
            <div className="space-y-3 text-sm">
              {aiExplanation.summary ? <p className="text-slate-200">{aiExplanation.summary}</p> : null}
              {(aiExplanation.confirmedCauses?.length ?? 0) > 0 ? (
                <div>
                  <p className="font-medium text-white">Confirmed causes</p>
                  <ul className="mt-1 list-disc pl-5 text-slate-300">
                    {aiExplanation.confirmedCauses?.map((cause) => <li key={cause}>{cause}</li>)}
                  </ul>
                </div>
              ) : null}
              {(aiExplanation.possibleCauses?.length ?? 0) > 0 ? (
                <div>
                  <p className="font-medium text-white">Possible causes</p>
                  <ul className="mt-1 list-disc pl-5 text-slate-300">
                    {aiExplanation.possibleCauses?.map((cause) => <li key={cause}>{cause}</li>)}
                  </ul>
                </div>
              ) : null}
              {(aiExplanation.suggestedActions?.length ?? 0) > 0 ? (
                <div>
                  <p className="font-medium text-white">Suggested actions</p>
                  <ul className="mt-1 list-disc pl-5 text-slate-300">
                    {aiExplanation.suggestedActions?.map((action) => <li key={action}>{action}</li>)}
                  </ul>
                </div>
              ) : null}
              {aiExplanation.retryAdvice ? (
                <p className="text-slate-300">
                  <span className="font-medium text-white">Retry advice: </span>
                  {aiExplanation.retryAdvice}
                </p>
              ) : null}
            </div>
          ) : null}
        </section>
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
            {detail.steps.map((step, stepIndex) => (
              <article
                key={`${step.nodeId}|${step.invocationKey ?? ''}|${step.branchKey ?? ''}|${stepIndex}`}
                className="rounded-xl border border-slate-800 bg-slate-900/50 p-4"
              >
                <header className="flex flex-wrap items-center gap-2">
                  <h3 className="text-sm font-semibold text-white">
                    {step.nodeName ?? step.nodeId}
                  </h3>
                  <span className="text-xs text-slate-500">{step.nodeId}</span>
                  <span className="text-xs text-slate-500">{step.nodeType}</span>
                  {step.invocationKey ? (
                    <span className="rounded-full border border-violet-500/40 bg-violet-500/10 px-2 py-0.5 font-mono text-xs font-semibold text-violet-300">
                      iteration {step.invocationKey}
                    </span>
                  ) : null}
                  {step.branchKey ? (
                    <span className="rounded-full border border-sky-500/40 bg-sky-500/10 px-2 py-0.5 font-mono text-xs font-semibold text-sky-300">
                      branch {step.branchKey}
                    </span>
                  ) : null}
                  <span className="text-xs text-slate-500">
                    attempt {step.attempt}{step.maxAttempts ? ` / ${step.maxAttempts}` : ''}
                    {step.resumeAt ? ` · next retry ${formatDate(step.resumeAt)}` : ''}
                    {step.durationMs !== undefined ? ` · ${formatDuration(step.durationMs)}` : ''}
                  </span>
                  {step.outcomeUncertain ? (
                    <span className="rounded-full border border-amber-500/40 bg-amber-500/10 px-2 py-0.5 text-xs font-semibold text-amber-300">
                      Outcome uncertain
                    </span>
                  ) : null}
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
        <h2 className="text-base font-semibold text-white">Execution attempts</h2>
        {attempts.length === 0 ? (
          <p className="text-sm text-slate-400">No attempt history recorded yet.</p>
        ) : (
          <ol className="space-y-2 rounded-xl border border-slate-800 bg-slate-900/50 p-4 text-sm">
            {attempts.map((a) => (
              <li key={a.id} className="flex flex-wrap gap-x-3 gap-y-0.5">
                <span className="font-semibold text-slate-200">#{a.attemptNo} ({a.triggeredBy})</span>
                <span className="text-slate-300">{a.status}</span>
                {a.errorCode ? <span className="text-rose-300">{a.errorCode}{a.failureKind ? ` · ${a.failureKind}` : ''}</span> : null}
                {a.nextRetryAt ? <span className="text-slate-400">next retry {formatDate(a.nextRetryAt)}</span> : null}
                <span className="font-mono text-xs text-slate-500">{formatDate(a.startedAt ?? a.createdAt)}</span>
                {a.durationMs !== undefined ? <span className="text-slate-500">{formatDuration(a.durationMs)}</span> : null}
              </li>
            ))}
          </ol>
        )}
        <h3 className="text-sm font-semibold text-white">Step attempts / retries</h3>
        {stepAttempts.length === 0 ? (
          <p className="text-sm text-slate-400">No step attempts recorded yet.</p>
        ) : (
          <ol className="space-y-2 rounded-xl border border-slate-800 bg-slate-900/50 p-4 text-sm">
            {stepAttempts.map((a) => (
              <li key={a.id} className="flex flex-wrap gap-x-3 gap-y-0.5">
                <span className="font-mono text-xs text-cyan-300">{a.nodeId}</span>
                <span className="text-slate-300">#{a.attemptNo} · {a.status}</span>
                {a.errorCode ? <span className="text-rose-300">{a.errorCode}</span> : null}
                {a.outcomeUncertain ? <span className="text-amber-300">uncertain outcome</span> : null}
                <span className="font-mono text-xs text-slate-500">{formatDate(a.startedAt ?? a.createdAt)}</span>
              </li>
            ))}
          </ol>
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
