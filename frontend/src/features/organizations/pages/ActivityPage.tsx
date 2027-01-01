import { useEffect, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import type { ApiErrorInfo } from '../../../lib/apiErrors';
import { AUDIT_ACTION_TYPES, AUDIT_RESOURCE_TYPES, getAuditEvent, listActivity } from '../api/activityApi';
import type {
  AuditActionType,
  AuditEvent,
  AuditPagination,
  AuditResourceType,
} from '../api/activityApi';
import { listMembers } from '../api/organizationApi';
import type { OrganizationMember } from '../api/organizationApi';
import { AuditActionBadge } from '../components/AuditActionBadge';

const PAGE_SIZE = 20;

const ACTION_OPTIONS: { value: AuditActionType | 'ALL'; label: string }[] = [
  { value: 'ALL', label: 'All actions' },
  ...AUDIT_ACTION_TYPES.map((action) => ({
    value: action,
    label: action
      .toLowerCase()
      .split('_')
      .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
      .join(' '),
  })),
];

const RESOURCE_OPTIONS: { value: AuditResourceType | 'ALL'; label: string }[] = [
  { value: 'ALL', label: 'All resources' },
  ...AUDIT_RESOURCE_TYPES.map((resource) => ({
    value: resource,
    label: resource
      .toLowerCase()
      .split('_')
      .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
      .join(' '),
  })),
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

function toIsoInstant(value: string): string | undefined {
  if (!value) {
    return undefined;
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? undefined : date.toISOString();
}

const SELECT_CLASSES =
  'rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none';

export function ActivityPage() {
  const { organizationId = '' } = useParams();

  const [actionFilter, setActionFilter] = useState<AuditActionType | 'ALL'>('ALL');
  const [actorFilter, setActorFilter] = useState<string>('ALL');
  const [resourceFilter, setResourceFilter] = useState<AuditResourceType | 'ALL'>('ALL');
  const [fromFilter, setFromFilter] = useState('');
  const [toFilter, setToFilter] = useState('');
  const [page, setPage] = useState(0);

  const [members, setMembers] = useState<OrganizationMember[]>([]);
  const [items, setItems] = useState<AuditEvent[]>([]);
  const [pagination, setPagination] = useState<AuditPagination | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiErrorInfo | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  const [selected, setSelected] = useState<AuditEvent | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const restricted = error?.code === 'ACCESS_DENIED' || error?.status === 403;
  const hasFilters =
    actionFilter !== 'ALL' || actorFilter !== 'ALL' || resourceFilter !== 'ALL' || fromFilter !== '' || toFilter !== '';

  // Actor filter options come from the member list (best-effort: any member may list members).
  useEffect(() => {
    let active = true;
    listMembers(organizationId)
      .then((result) => {
        if (active) {
          setMembers(result);
        }
      })
      .catch(() => {
        if (active) {
          setMembers([]);
        }
      });
    return () => {
      active = false;
    };
  }, [organizationId]);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    listActivity(organizationId, {
      page,
      size: PAGE_SIZE,
      ...(actionFilter !== 'ALL' ? { actionType: actionFilter } : {}),
      ...(actorFilter !== 'ALL' ? { actorId: actorFilter } : {}),
      ...(resourceFilter !== 'ALL' ? { resourceType: resourceFilter } : {}),
      ...(toIsoInstant(fromFilter) ? { from: toIsoInstant(fromFilter) } : {}),
      ...(toIsoInstant(toFilter) ? { to: toIsoInstant(toFilter) } : {}),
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
        setError(extractApiError(requestError));
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [organizationId, page, actionFilter, actorFilter, resourceFilter, fromFilter, toFilter, reloadKey]);

  async function handleShowDetails(event: AuditEvent) {
    setDetailLoading(true);
    setDetailError(null);
    setSelected(event);
    try {
      const detail = await getAuditEvent(organizationId, event.id);
      setSelected(detail);
    } catch (err) {
      setDetailError(extractApiError(err).message);
    } finally {
      setDetailLoading(false);
    }
  }

  function handleActionChange(event: ChangeEvent<HTMLSelectElement>) {
    setActionFilter(event.target.value as AuditActionType | 'ALL');
    setPage(0);
  }

  function handleActorChange(event: ChangeEvent<HTMLSelectElement>) {
    setActorFilter(event.target.value);
    setPage(0);
  }

  function handleResourceChange(event: ChangeEvent<HTMLSelectElement>) {
    setResourceFilter(event.target.value as AuditResourceType | 'ALL');
    setPage(0);
  }

  function handleFromChange(event: ChangeEvent<HTMLInputElement>) {
    setFromFilter(event.target.value);
    setPage(0);
  }

  function handleToChange(event: ChangeEvent<HTMLInputElement>) {
    setToFilter(event.target.value);
    setPage(0);
  }

  function actorLabel(event: AuditEvent): string {
    if (event.actorDisplayName) {
      return event.actorDisplayName;
    }
    return event.actorEmail ?? 'System';
  }

  const totalPages = pagination?.totalPages ?? 0;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-white">Activity</h1>
          <p className="mt-1 text-sm text-slate-400">
            Audit trail of organization, workflow, and integration changes. Visible to owners and admins.
          </p>
          <p className="mt-2 flex gap-4 text-sm">
            <Link to={`/organizations/${organizationId}/team`} className="font-medium text-cyan-300 hover:text-cyan-200">
              Team
            </Link>
            <Link to={`/organizations/${organizationId}/settings`} className="font-medium text-cyan-300 hover:text-cyan-200">
              Settings
            </Link>
          </p>
        </div>
        <Button variant="secondary" onClick={() => setReloadKey((value) => value + 1)}>
          Refresh
        </Button>
      </div>

      {restricted ? (
        <Alert tone="info">
          Only organization owners and admins can view audit activity. {error?.message ?? ''}
        </Alert>
      ) : (
        <>
          <div className="flex flex-wrap items-end gap-3">
            <div className="space-y-1.5">
              <label htmlFor="activity-action-filter" className="text-sm text-slate-300">
                Action type
              </label>
              <select
                id="activity-action-filter"
                value={actionFilter}
                onChange={handleActionChange}
                className={SELECT_CLASSES}
              >
                {ACTION_OPTIONS.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="space-y-1.5">
              <label htmlFor="activity-actor-filter" className="text-sm text-slate-300">
                Actor
              </label>
              <select
                id="activity-actor-filter"
                value={actorFilter}
                onChange={handleActorChange}
                className={SELECT_CLASSES}
              >
                <option value="ALL">All actors</option>
                {members.map((member) => (
                  <option key={member.userId} value={member.userId}>
                    {member.fullName ?? member.email ?? member.userId}
                  </option>
                ))}
              </select>
            </div>
            <div className="space-y-1.5">
              <label htmlFor="activity-resource-filter" className="text-sm text-slate-300">
                Resource type
              </label>
              <select
                id="activity-resource-filter"
                value={resourceFilter}
                onChange={handleResourceChange}
                className={SELECT_CLASSES}
              >
                {RESOURCE_OPTIONS.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="space-y-1.5">
              <label htmlFor="activity-from-filter" className="text-sm text-slate-300">
                From
              </label>
              <input
                id="activity-from-filter"
                type="datetime-local"
                value={fromFilter}
                onChange={handleFromChange}
                className={SELECT_CLASSES}
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="activity-to-filter" className="text-sm text-slate-300">
                To
              </label>
              <input
                id="activity-to-filter"
                type="datetime-local"
                value={toFilter}
                onChange={handleToChange}
                className={SELECT_CLASSES}
              />
            </div>
          </div>

          {error !== null ? (
            <div className="space-y-3">
              <Alert tone="error">{error.message}</Alert>
              <Button variant="secondary" size="sm" onClick={() => setReloadKey((value) => value + 1)}>
                Retry
              </Button>
            </div>
          ) : null}

          {loading && items.length === 0 ? (
            <p role="status" className="text-sm text-slate-400">
              Loading activity…
            </p>
          ) : items.length === 0 && error === null ? (
            <div className="rounded-xl border border-slate-800 bg-slate-900/50 px-6 py-10 text-center">
              <p className="text-sm font-medium text-white">
                {hasFilters ? 'No activity matches your filters' : 'No activity yet'}
              </p>
              <p className="mt-1 text-sm text-slate-400">
                {hasFilters
                  ? 'Try widening the filters above.'
                  : 'Organization changes, workflow updates, and security events will appear here.'}
              </p>
            </div>
          ) : (
            <div className="overflow-x-auto rounded-xl border border-slate-800">
              <table className="w-full min-w-[720px] text-left text-sm">
                <thead className="bg-slate-900 text-slate-400">
                  <tr>
                    <th className="px-4 py-3 font-medium">Actor</th>
                    <th className="px-4 py-3 font-medium">Action</th>
                    <th className="px-4 py-3 font-medium">Resource</th>
                    <th className="px-4 py-3 font-medium">When</th>
                    <th className="px-4 py-3 font-medium">
                      <span className="sr-only">Details</span>
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800 bg-slate-950/60">
                  {items.map((event) => (
                    <tr key={event.id} className="hover:bg-slate-900/70">
                      <td className="px-4 py-3">
                        <span className="font-medium text-slate-200">{actorLabel(event)}</span>
                        {event.actorDisplayName && event.actorEmail ? (
                          <span className="block text-xs text-slate-500">{event.actorEmail}</span>
                        ) : null}
                      </td>
                      <td className="px-4 py-3">
                        <AuditActionBadge action={event.actionType} />
                        <span className="mt-1 block text-xs text-slate-400">{event.description}</span>
                      </td>
                      <td className="px-4 py-3 text-slate-300">
                        {event.resourceType}
                        {event.resourceName ? (
                          <span className="block text-xs text-slate-500">{event.resourceName}</span>
                        ) : null}
                      </td>
                      <td className="px-4 py-3 whitespace-nowrap text-slate-300">{formatDate(event.createdAt)}</td>
                      <td className="px-4 py-3">
                        <Button variant="secondary" size="sm" onClick={() => void handleShowDetails(event)}>
                          Details
                        </Button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {selected ? (
            <section aria-label="Event details" className="space-y-3 rounded-xl border border-slate-800 bg-slate-900/50 px-6 py-5">
              <div className="flex items-center justify-between gap-3">
                <h2 className="text-base font-medium text-white">Event details</h2>
                <Button variant="secondary" size="sm" onClick={() => setSelected(null)}>
                  Close
                </Button>
              </div>
              {detailLoading ? <p className="text-sm text-slate-400">Loading event details…</p> : null}
              {detailError ? <Alert tone="error">{detailError}</Alert> : null}
              <dl className="grid gap-2 text-sm sm:grid-cols-2">
                <div>
                  <dt className="text-slate-500">Description</dt>
                  <dd className="text-slate-200">{selected.description}</dd>
                </div>
                <div>
                  <dt className="text-slate-500">Actor</dt>
                  <dd className="text-slate-200">
                    {actorLabel(selected)}
                    {selected.actorEmail ? <span className="block text-xs text-slate-500">{selected.actorEmail}</span> : null}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">Resource</dt>
                  <dd className="text-slate-200">
                    {selected.resourceType}
                    {selected.resourceName ? `: ${selected.resourceName}` : ''}
                    {selected.resourceId ? <span className="block break-all text-xs text-slate-500">{selected.resourceId}</span> : null}
                  </dd>
                </div>
                <div>
                  <dt className="text-slate-500">When</dt>
                  <dd className="text-slate-200">{formatDate(selected.createdAt)}</dd>
                </div>
                <div>
                  <dt className="text-slate-500">Request ID</dt>
                  <dd className="text-slate-200">{selected.requestId ?? '—'}</dd>
                </div>
                <div>
                  <dt className="text-slate-500">Event ID</dt>
                  <dd className="break-all text-slate-200">{selected.id}</dd>
                </div>
              </dl>
              {selected.metadata != null ? (
                <div>
                  <h3 className="mb-1 text-sm font-medium text-slate-300">Metadata</h3>
                  <pre className="overflow-x-auto rounded-lg border border-slate-800 bg-slate-950 px-4 py-3 text-xs text-slate-300">
                    {JSON.stringify(selected.metadata, null, 2)}
                  </pre>
                </div>
              ) : null}
            </section>
          ) : null}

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
        </>
      )}
    </div>
  );
}
