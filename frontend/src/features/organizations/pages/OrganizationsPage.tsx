import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextAreaField } from '../../../components/ui/TextAreaField';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import { canViewAuditLog, useOrganizationStore } from '../../../stores/organizationStore';
import {
  createOrganization,
  listMyInvitations,
  listOrganizations,
  setActiveOrganization,
} from '../api/organizationApi';
import type { OrganizationInvitation } from '../api/organizationApi';

export function OrganizationsPage() {
  const organizations = useOrganizationStore((state) => state.organizations);
  const activeOrganizationId = useOrganizationStore((state) => state.activeOrganizationId);
  const setOrganizations = useOrganizationStore((state) => state.setOrganizations);
  const setActiveOrganizationId = useOrganizationStore((state) => state.setActiveOrganizationId);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [myInvitations, setMyInvitations] = useState<OrganizationInvitation[]>([]);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function reload() {
    setLoading(true);
    setError(null);
    try {
      const [orgs, invitations] = await Promise.all([
        listOrganizations(),
        listMyInvitations().catch(() => [] as OrganizationInvitation[]),
      ]);
      setOrganizations(orgs);
      setMyInvitations(invitations);
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void reload();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (creating) return;
    setCreating(true);
    setCreateError(null);
    setSuccess(null);
    try {
      const created = await createOrganization({
        name: name.trim(),
        description: description.trim() || undefined,
      });
      setActiveOrganizationId(created.id);
      setName('');
      setDescription('');
      setSuccess(`Organization “${created.name}” created and set active.`);
      await reload();
      setActiveOrganizationId(created.id);
    } catch (err) {
      setCreateError(extractApiError(err).message);
    } finally {
      setCreating(false);
    }
  }

  async function handleActivate(organizationId: string) {
    try {
      await setActiveOrganization(organizationId);
      setActiveOrganizationId(organizationId);
      setSuccess('Active organization updated.');
    } catch (err) {
      setError(extractApiError(err).message);
    }
  }

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl font-semibold text-white">Organizations</h1>
        <p className="mt-1 text-sm text-slate-400">
          Collaborate with your team. Resources are isolated per organization and roles are enforced by the backend.
        </p>
      </div>

      {error ? <Alert tone="error">{error}</Alert> : null}
      {success ? <Alert tone="success">{success}</Alert> : null}

      <section aria-label="Your organizations" className="space-y-3">
        <h2 className="text-lg font-medium text-white">Your organizations</h2>
        {loading ? (
          <p className="text-sm text-slate-400">Loading organizations…</p>
        ) : organizations.length === 0 ? (
          <Alert tone="info">No organizations yet. Create one below to get started.</Alert>
        ) : (
          <ul className="space-y-3">
            {organizations.map((org) => (
              <li
                key={org.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3"
              >
                <div className="min-w-0">
                  <p className="truncate font-medium text-white">
                    {org.name}
                    {org.id === activeOrganizationId ? (
                      <span className="ml-2 rounded-full bg-cyan-500/15 px-2 py-0.5 text-xs font-semibold text-cyan-300">
                        Active
                      </span>
                    ) : null}
                  </p>
                  <p className="text-xs text-slate-400">
                    {org.memberCount} member{org.memberCount === 1 ? '' : 's'}
                    {org.role ? ` · your role: ${org.role}` : ''}
                  </p>
                </div>
                <div className="flex flex-wrap gap-2">
                  {org.id !== activeOrganizationId ? (
                    <Button variant="secondary" size="sm" onClick={() => void handleActivate(org.id)}>
                      Make active
                    </Button>
                  ) : null}
                  <Link
                    to={`/organizations/${org.id}/team`}
                    className="inline-flex items-center rounded-lg border border-slate-700 bg-slate-900 px-3 py-1.5 text-xs font-semibold text-slate-100 hover:border-slate-500"
                  >
                    Team
                  </Link>
                  <Link
                    to={`/organizations/${org.id}/settings`}
                    className="inline-flex items-center rounded-lg border border-slate-700 bg-slate-900 px-3 py-1.5 text-xs font-semibold text-slate-100 hover:border-slate-500"
                  >
                    Settings
                  </Link>
                  {canViewAuditLog(org.role ?? null) ? (
                    <Link
                      to={`/organizations/${org.id}/activity`}
                      className="inline-flex items-center rounded-lg border border-slate-700 bg-slate-900 px-3 py-1.5 text-xs font-semibold text-slate-100 hover:border-slate-500"
                    >
                      Activity
                    </Link>
                  ) : null}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      {myInvitations.length > 0 ? (
        <section aria-label="Pending invitations for you" className="space-y-3">
          <h2 className="text-lg font-medium text-white">Pending invitations for you</h2>
          <ul className="space-y-2">
            {myInvitations.map((invitation) => (
              <li
                key={invitation.id}
                className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3 text-sm text-slate-200"
              >
                <span>
                  Invited as {invitation.role} · expires {new Date(invitation.expiresAt).toLocaleDateString()}
                </span>
                <Link to="/invitations/accept" className="font-medium text-cyan-300 hover:text-cyan-200">
                  Open invitation
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      <section aria-label="Create organization" className="space-y-3">
        <h2 className="text-lg font-medium text-white">Create organization</h2>
        <form onSubmit={handleCreate} className="max-w-xl space-y-4">
          {createError ? <Alert tone="error">{createError}</Alert> : null}
          <TextField
            label="Organization name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            required
            maxLength={120}
            placeholder="Acme Inc."
          />
          <TextAreaField
            label="Description (optional)"
            value={description}
            onChange={(event) => setDescription(event.target.value)}
            maxLength={1000}
            rows={3}
          />
          <Button type="submit" disabled={creating || name.trim() === ''}>
            {creating ? 'Creating…' : 'Create organization'}
          </Button>
        </form>
      </section>
    </div>
  );
}
