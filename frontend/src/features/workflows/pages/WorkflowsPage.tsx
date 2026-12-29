import { useEffect, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import { listWorkflows, rotateWebhookSecret, rotateWebhookToken } from '../api/workflowApi';
import type {
  CreatedWorkflow,
  ListWorkflowsParams,
  WorkflowPagination,
  WorkflowStatus,
  WorkflowSummary,
  WorkflowTriggerType,
} from '../api/workflowApi';
import { CreateWorkflowDialog } from '../components/CreateWorkflowDialog';
import { WebhookUrlNotice } from '../components/WebhookUrlNotice';
import { WorkflowStatusBadge } from '../components/WorkflowStatusBadge';

const PAGE_SIZE = 10;
const SEARCH_DEBOUNCE_MS = 300;

const STATUS_OPTIONS: { value: WorkflowStatus | 'ALL'; label: string }[] = [
  { value: 'ALL', label: 'All statuses' },
  { value: 'DRAFT', label: 'Draft' },
  { value: 'ACTIVE', label: 'Active' },
  { value: 'INACTIVE', label: 'Inactive' },
];

const TRIGGER_LABELS: Record<WorkflowTriggerType, string> = {
  WEBHOOK: 'Webhook',
  MANUAL: 'Manual',
  SCHEDULE: 'Schedule',
  APP_EVENT: 'App event',
};

const dateFormatter = new Intl.DateTimeFormat(undefined, {
  dateStyle: 'medium',
  timeStyle: 'short',
});

function formatDate(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : dateFormatter.format(date);
}

type CreatedNotice = {
  name: string;
  webhookUrl?: string;
};

export function WorkflowsPage() {
  const [searchInput, setSearchInput] = useState('');
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<WorkflowStatus | 'ALL'>('ALL');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<WorkflowSummary[]>([]);
  const [pagination, setPagination] = useState<WorkflowPagination | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [createdNotice, setCreatedNotice] = useState<CreatedNotice | null>(null);
  const [rotatedNotice, setRotatedNotice] = useState<{ label: string; value: string } | null>(null);
  const [rotatingId, setRotatingId] = useState<string | null>(null);

  useEffect(() => {
    const trimmed = searchInput.trim();
    if (trimmed === query) {
      return undefined;
    }
    const timeout = window.setTimeout(() => {
      setQuery(trimmed);
      setPage(0);
    }, SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(timeout);
  }, [searchInput, query]);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    const params: ListWorkflowsParams = { page, size: PAGE_SIZE };
    if (statusFilter !== 'ALL') {
      params.status = statusFilter;
    }
    if (query !== '') {
      params.q = query;
    }

    listWorkflows(params)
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
  }, [page, query, statusFilter, reloadKey]);

  async function handleRotateToken(item: WorkflowSummary) {
    setRotatingId(item.id);
    setError(null);
    try {
      const rotated = await rotateWebhookToken(item.id);
      setRotatedNotice({
        label: `New webhook URL for “${item.name}” (shown only once — the previous URL no longer works):`,
        value: rotated.url,
      });
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setRotatingId(null);
    }
  }

  async function handleRotateSecret(item: WorkflowSummary) {
    setRotatingId(item.id);
    setError(null);
    try {
      const rotated = await rotateWebhookSecret(item.id);
      setRotatedNotice({
        label: `New webhook signing secret for “${item.name}” (shown only once — update your sender to sign with this secret):`,
        value: rotated.secret,
      });
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setRotatingId(null);
    }
  }

  function handleStatusChange(event: ChangeEvent<HTMLSelectElement>) {
    setStatusFilter(event.target.value as WorkflowStatus | 'ALL');
    setPage(0);
  }

  function handleCreated(created: CreatedWorkflow) {
    setCreateOpen(false);
    setCreatedNotice({
      name: created.name,
      ...(created.webhook !== undefined ? { webhookUrl: created.webhook.url } : {}),
    });
    setSearchInput('');
    setQuery('');
    setStatusFilter('ALL');
    setPage(0);
    setReloadKey((value) => value + 1);
  }

  const hasFilters = query !== '' || statusFilter !== 'ALL';
  const totalElements = pagination?.totalElements ?? 0;

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <p className="text-xs font-semibold uppercase tracking-[0.2em] text-cyan-400">Automation</p>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight text-white sm:text-3xl">
            Workflows
          </h1>
          <p className="mt-2 text-sm text-slate-400">
            Create and manage the workflows owned by your account.
          </p>
        </div>
        <div className="flex gap-2">
          <Link
            to="/ai-builder"
            className="inline-flex items-center justify-center rounded-lg border border-slate-700 bg-slate-900 px-4 py-2.5 text-sm font-semibold text-slate-100 transition hover:border-slate-500 hover:bg-slate-800 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-400"
          >
            Create with AI
          </Link>
          <Button onClick={() => setCreateOpen(true)}>New workflow</Button>
        </div>
      </header>

      {rotatedNotice !== null ? (
        <Alert tone="success">
          <p className="font-medium">{rotatedNotice.label}</p>
          <p className="mt-2 break-all font-mono text-sm">{rotatedNotice.value}</p>
          <div className="mt-2">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => {
                void navigator.clipboard?.writeText(rotatedNotice.value);
              }}
            >
              Copy
            </Button>
          </div>
        </Alert>
      ) : null}

      {createdNotice !== null ? (
        <Alert tone="success">
          <p className="font-medium">Workflow “{createdNotice.name}” created.</p>
          {createdNotice.webhookUrl !== undefined ? (
            <WebhookUrlNotice key={createdNotice.webhookUrl} url={createdNotice.webhookUrl} />
          ) : null}
        </Alert>
      ) : null}

      <section
        aria-labelledby="workflow-list-heading"
        className="rounded-2xl border border-slate-800 bg-slate-900/60"
      >
        <h2 id="workflow-list-heading" className="sr-only">
          Your workflows
        </h2>

        <div className="flex flex-wrap items-end gap-4 border-b border-slate-800 p-4">
          <div className="min-w-[220px] flex-1 space-y-1.5">
            <label
              htmlFor="workflow-search"
              className="block text-sm font-medium text-slate-200"
            >
              Search workflows
            </label>
            <input
              id="workflow-search"
              type="search"
              value={searchInput}
              onChange={(event) => setSearchInput(event.target.value)}
              placeholder="Search by name or description"
              className="block w-full rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 placeholder:text-slate-600 focus:border-cyan-400 focus:outline-none focus:ring-2 focus:ring-cyan-500/30"
            />
          </div>

          <div className="space-y-1.5">
            <label
              htmlFor="workflow-status-filter"
              className="block text-sm font-medium text-slate-200"
            >
              Status
            </label>
            <select
              id="workflow-status-filter"
              value={statusFilter}
              onChange={handleStatusChange}
              className="block rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none focus:ring-2 focus:ring-cyan-500/30"
            >
              {STATUS_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>

          {pagination !== null ? (
            <p className="ml-auto text-xs text-slate-400">
              {totalElements === 1 ? '1 workflow' : `${totalElements} workflows`}
            </p>
          ) : null}
        </div>

        {error !== null ? (
          <div className="space-y-3 p-6">
            <Alert tone="error">{error}</Alert>
            <Button variant="secondary" onClick={() => setReloadKey((value) => value + 1)}>
              Retry
            </Button>
          </div>
        ) : loading ? (
          <p role="status" className="p-6 text-sm text-slate-400">
            Loading workflows…
          </p>
        ) : items.length === 0 ? (
          <div className="space-y-3 p-8 text-center">
            <p className="text-sm font-medium text-white">
              {hasFilters ? 'No workflows match your filters.' : 'No workflows yet.'}
            </p>
            <p className="text-sm text-slate-400">
              {hasFilters
                ? 'Try a different search or status filter.'
                : 'Create your first workflow to get started.'}
            </p>
            {!hasFilters ? (
              <Button onClick={() => setCreateOpen(true)}>Create workflow</Button>
            ) : null}
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[720px] text-left text-sm">
              <caption className="sr-only">Your workflows</caption>
              <thead>
                <tr className="border-b border-slate-800 text-xs uppercase tracking-wide text-slate-500">
                  <th scope="col" className="px-4 py-3 font-medium">
                    Name
                  </th>
                  <th scope="col" className="px-4 py-3 font-medium">
                    Status
                  </th>
                  <th scope="col" className="px-4 py-3 font-medium">
                    Trigger
                  </th>
                  <th scope="col" className="px-4 py-3 font-medium">
                    Version
                  </th>
                  <th scope="col" className="px-4 py-3 font-medium">
                    Updated
                  </th>
                  <th scope="col" className="px-4 py-3 font-medium">
                    Webhook actions
                  </th>
                </tr>
              </thead>
              <tbody>
                {items.map((item) => (
                  <tr
                    key={item.id}
                    className="border-b border-slate-800/70 last:border-b-0 hover:bg-slate-800/30"
                  >
                    <td className="px-4 py-3">
                      <Link
                        to={`/workflows/${item.id}/editor`}
                        state={{ workflowName: item.name }}
                        className="font-medium text-white underline-offset-4 hover:text-cyan-300 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-400"
                      >
                        {item.name}
                      </Link>
                      {item.description !== undefined && item.description !== '' ? (
                        <p className="mt-0.5 max-w-md truncate text-xs text-slate-400">
                          {item.description}
                        </p>
                      ) : null}
                    </td>
                    <td className="px-4 py-3">
                      <WorkflowStatusBadge status={item.status} />
                    </td>
                    <td className="px-4 py-3 text-slate-300">
                      {item.triggerType !== undefined ? TRIGGER_LABELS[item.triggerType] : '—'}
                    </td>
                    <td className="px-4 py-3 text-slate-300">v{item.latestVersion}</td>
                    <td className="px-4 py-3 text-slate-400">
                      <time dateTime={item.updatedAt}>{formatDate(item.updatedAt)}</time>
                    </td>
                    <td className="px-4 py-3">
                      {item.triggerType === 'WEBHOOK' ? (
                        <div className="flex flex-wrap gap-2">
                          <Button
                            variant="secondary"
                            size="sm"
                            disabled={rotatingId === item.id}
                            onClick={() => {
                              void handleRotateToken(item);
                            }}
                          >
                            Rotate URL
                          </Button>
                          <Button
                            variant="secondary"
                            size="sm"
                            disabled={rotatingId === item.id}
                            onClick={() => {
                              void handleRotateSecret(item);
                            }}
                          >
                            Rotate secret
                          </Button>
                        </div>
                      ) : (
                        <span className="text-slate-500">—</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {pagination !== null && !loading && error === null && pagination.totalPages > 1 ? (
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-800 px-4 py-3">
            <p className="text-xs text-slate-400">
              Page {pagination.page + 1} of {pagination.totalPages}
            </p>
            <div className="flex gap-2">
              <Button
                variant="secondary"
                onClick={() => setPage((value) => Math.max(0, value - 1))}
                disabled={pagination.page <= 0}
              >
                Previous
              </Button>
              <Button
                variant="secondary"
                onClick={() => setPage((value) => value + 1)}
                disabled={pagination.page + 1 >= pagination.totalPages}
              >
                Next
              </Button>
            </div>
          </div>
        ) : null}
      </section>

      {createOpen ? (
        <CreateWorkflowDialog
          onClose={() => setCreateOpen(false)}
          onCreated={handleCreated}
        />
      ) : null}
    </div>
  );
}
