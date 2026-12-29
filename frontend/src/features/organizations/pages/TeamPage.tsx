import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import { useAuthStore } from '../../../stores/authStore';
import { canManageMembers } from '../../../stores/organizationStore';
import type { OrganizationRole } from '../../../stores/organizationStore';
import {
  cancelInvitation,
  inviteMember,
  listInvitations,
  listMembers,
  removeMember,
  updateMemberRole,
} from '../api/organizationApi';
import type { CreatedInvitation, OrganizationInvitation, OrganizationMember } from '../api/organizationApi';

const ASSIGNABLE_ROLES: OrganizationRole[] = ['ADMIN', 'EDITOR', 'VIEWER'];

export function TeamPage() {
  const { organizationId = '' } = useParams();
  const currentUser = useAuthStore((state) => state.user);

  const [members, setMembers] = useState<OrganizationMember[]>([]);
  const [invitations, setInvitations] = useState<OrganizationInvitation[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [invitationsHidden, setInvitationsHidden] = useState(false);

  const [inviteEmail, setInviteEmail] = useState('');
  const [inviteRole, setInviteRole] = useState<OrganizationRole>('EDITOR');
  const [inviting, setInviting] = useState(false);
  const [createdInvitation, setCreatedInvitation] = useState<CreatedInvitation | null>(null);

  const myMembership = members.find((member) => member.userId === currentUser?.id);
  const myRole = myMembership?.role ?? null;
  const canManage = canManageMembers(myRole);

  async function reload() {
    setLoading(true);
    setError(null);
    try {
      const memberList = await listMembers(organizationId);
      setMembers(memberList);
      try {
        setInvitations(await listInvitations(organizationId));
        setInvitationsHidden(false);
      } catch {
        setInvitations([]);
        setInvitationsHidden(true);
      }
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void reload();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [organizationId]);

  async function handleInvite(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inviting) return;
    setInviting(true);
    setError(null);
    setSuccess(null);
    setCreatedInvitation(null);
    try {
      const created = await inviteMember(organizationId, {
        email: inviteEmail.trim(),
        role: inviteRole,
      });
      setCreatedInvitation(created);
      setInviteEmail('');
      setSuccess('Invitation created. Share the link below with the invitee (shown once).');
      await reload();
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setInviting(false);
    }
  }

  async function handleRoleChange(member: OrganizationMember, role: OrganizationRole) {
    setError(null);
    setSuccess(null);
    try {
      await updateMemberRole(organizationId, member.userId, role);
      setSuccess(`Updated role for ${member.email ?? member.userId} to ${role}.`);
      await reload();
    } catch (err) {
      setError(extractApiError(err).message);
      await reload();
    }
  }

  async function handleRemove(member: OrganizationMember) {
    const label = member.email ?? member.fullName ?? 'this member';
    if (!window.confirm(`Remove ${label} from this organization?`)) return;
    setError(null);
    try {
      await removeMember(organizationId, member.userId);
      setSuccess(`Removed ${label}.`);
      await reload();
    } catch (err) {
      setError(extractApiError(err).message);
    }
  }

  async function handleCancel(invitation: OrganizationInvitation) {
    setError(null);
    try {
      await cancelInvitation(organizationId, invitation.id);
      setSuccess('Invitation cancelled.');
      await reload();
    } catch (err) {
      setError(extractApiError(err).message);
    }
  }

  const pendingInvitations = invitations.filter((invitation) => invitation.status === 'PENDING');

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl font-semibold text-white">Team</h1>
        <p className="mt-1 text-sm text-slate-400">
          Members and invitations for this organization. Roles are enforced by the backend.
        </p>
      </div>

      {error ? <Alert tone="error">{error}</Alert> : null}
      {success ? <Alert tone="success">{success}</Alert> : null}

      {createdInvitation ? (
        <Alert tone="info">
          <span className="block font-medium">Invitation link (shown once):</span>
          <span className="mt-1 block break-all">{createdInvitation.invitationLink}</span>
        </Alert>
      ) : null}

      <section aria-label="Members" className="space-y-3">
        <h2 className="text-lg font-medium text-white">Members</h2>
        {loading ? (
          <p className="text-sm text-slate-400">Loading members…</p>
        ) : members.length === 0 ? (
          <Alert tone="info">No members found. You may not have access to this organization.</Alert>
        ) : (
          <ul className="space-y-2">
            {members.map((member) => {
              const isSelf = member.userId === currentUser?.id;
              const isOwner = member.role === 'OWNER';
              return (
                <li
                  key={member.id}
                  className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3"
                >
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-white">
                      {member.fullName ?? member.email ?? member.userId}
                      {isSelf ? <span className="ml-2 text-xs text-slate-400">(you)</span> : null}
                    </p>
                    <p className="truncate text-xs text-slate-400">{member.email ?? ''}</p>
                  </div>
                  <div className="flex items-center gap-2">
                    {canManage && !isOwner && !isSelf ? (
                      <select
                        aria-label={`Role for ${member.email ?? member.userId}`}
                        className="rounded-lg border border-slate-700 bg-slate-950 px-2 py-1.5 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
                        value={member.role}
                        onChange={(event) =>
                          void handleRoleChange(member, event.target.value as OrganizationRole)
                        }
                      >
                        {ASSIGNABLE_ROLES.map((role) => (
                          <option key={role} value={role}>
                            {role}
                          </option>
                        ))}
                      </select>
                    ) : (
                      <span className="rounded-full border border-slate-700 px-2.5 py-1 text-xs font-semibold text-slate-300">
                        {member.role}
                      </span>
                    )}
                    {canManage && !isOwner && !isSelf ? (
                      <Button variant="danger" size="sm" onClick={() => void handleRemove(member)}>
                        Remove
                      </Button>
                    ) : null}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      {canManage ? (
        <section aria-label="Invite member" className="space-y-3">
          <h2 className="text-lg font-medium text-white">Invite member</h2>
          <form onSubmit={handleInvite} className="flex max-w-xl flex-wrap items-end gap-3">
            <div className="min-w-56 flex-1">
              <TextField
                label="Email address"
                type="email"
                value={inviteEmail}
                onChange={(event) => setInviteEmail(event.target.value)}
                required
                placeholder="teammate@example.com"
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="invite-role" className="block text-sm font-medium text-slate-200">
                Role
              </label>
              <select
                id="invite-role"
                className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
                value={inviteRole}
                onChange={(event) => setInviteRole(event.target.value as OrganizationRole)}
              >
                {ASSIGNABLE_ROLES.map((role) => (
                  <option key={role} value={role}>
                    {role}
                  </option>
                ))}
              </select>
            </div>
            <Button type="submit" disabled={inviting || inviteEmail.trim() === ''}>
              {inviting ? 'Inviting…' : 'Invite'}
            </Button>
          </form>
        </section>
      ) : (
        <Alert tone="info">Only organization owners and admins can invite members or change roles.</Alert>
      )}

      <section aria-label="Pending invitations" className="space-y-3">
        <h2 className="text-lg font-medium text-white">Pending invitations</h2>
        {invitationsHidden ? (
          <Alert tone="info">Invitation details are visible to owners and admins only.</Alert>
        ) : pendingInvitations.length === 0 ? (
          <Alert tone="info">No pending invitations.</Alert>
        ) : (
          <ul className="space-y-2">
            {pendingInvitations.map((invitation) => (
              <li
                key={invitation.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-3 text-sm text-slate-200"
              >
                <span>
                  {invitation.email} · {invitation.role} · expires{' '}
                  {new Date(invitation.expiresAt).toLocaleDateString()}
                </span>
                {canManage ? (
                  <Button variant="danger" size="sm" onClick={() => void handleCancel(invitation)}>
                    Cancel
                  </Button>
                ) : null}
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
