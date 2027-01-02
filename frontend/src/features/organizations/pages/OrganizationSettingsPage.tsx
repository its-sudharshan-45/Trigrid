import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextAreaField } from '../../../components/ui/TextAreaField';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import { useAuthStore } from '../../../stores/authStore';
import { useOrganizationStore } from '../../../stores/organizationStore';
import { deleteOrganization, getOrganization, updateOrganization } from '../api/organizationApi';

export function OrganizationSettingsPage() {
  const { organizationId = '' } = useParams();
  const navigate = useNavigate();
  const currentUser = useAuthStore((state) => state.user);
  const setOrganizations = useOrganizationStore((state) => state.setOrganizations);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [ownerId, setOwnerId] = useState<string | null>(null);
  const [role, setRole] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [deleting, setDeleting] = useState(false);

  const isOwner = role === 'OWNER' || (ownerId !== null && ownerId === currentUser?.id);
  const canEdit = role === 'OWNER' || role === 'ADMIN';

  useEffect(() => {
    let cancelled = false;
    getOrganization(organizationId)
      .then((org) => {
        if (cancelled) return;
        setName(org.name);
        setDescription(org.description ?? '');
        setOwnerId(org.ownerId);
        setRole(org.role ?? null);
      })
      .catch((err) => {
        if (!cancelled) setError(extractApiError(err).message);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [organizationId]);

  async function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (saving) return;
    setSaving(true);
    setError(null);
    setSuccess(null);
    try {
      const updated = await updateOrganization(organizationId, {
        name: name.trim(),
        description: description.trim() || undefined,
      });
      setName(updated.name);
      setSuccess('Organization settings saved.');
      // Read the latest list at completion time, not the render-captured one:
      // the list may have changed while the request was in flight.
      setOrganizations(
        useOrganizationStore.getState().organizations
          .map((org) => (org.id === updated.id ? { ...org, ...updated } : org)),
      );
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setSaving(false);
    }
  }

  async function handleDelete() {
    if (!window.confirm('Delete this organization? Resources fall back to owner-only access. This cannot be undone.')) {
      return;
    }
    setDeleting(true);
    setError(null);
    try {
      await deleteOrganization(organizationId);
      setOrganizations(
        useOrganizationStore.getState().organizations.filter((org) => org.id !== organizationId),
      );
      navigate('/organizations', { replace: true });
    } catch (err) {
      setError(extractApiError(err).message);
      setDeleting(false);
    }
  }

  if (loading) {
    return <p className="text-sm text-slate-400">Loading organization settings…</p>;
  }

  return (
    <div className="max-w-xl space-y-8">
      <div>
        <h1 className="text-2xl font-semibold text-white">Organization settings</h1>
        <p className="mt-1 text-sm text-slate-400">
          {role ? `Your role: ${role}. ` : ''}
          Only owners and admins can change these settings.
        </p>
      </div>

      {error ? <Alert tone="error">{error}</Alert> : null}
      {success ? <Alert tone="success">{success}</Alert> : null}

      <form onSubmit={handleSave} className="space-y-4">
        <TextField
          label="Organization name"
          value={name}
          onChange={(event) => setName(event.target.value)}
          required
          maxLength={120}
          disabled={!canEdit}
        />
        <TextAreaField
          label="Description"
          value={description}
          onChange={(event) => setDescription(event.target.value)}
          maxLength={1000}
          rows={3}
          disabled={!canEdit}
        />
        {canEdit ? (
          <Button type="submit" disabled={saving || name.trim() === ''}>
            {saving ? 'Saving…' : 'Save changes'}
          </Button>
        ) : (
          <Alert tone="info">You have read-only access to these settings.</Alert>
        )}
      </form>

      {isOwner ? (
        <section aria-label="Danger zone" className="space-y-3 rounded-xl border border-rose-500/30 bg-rose-500/5 px-4 py-4">
          <h2 className="font-medium text-rose-200">Danger zone</h2>
          <p className="text-sm text-slate-300">
            Deleting the organization removes all memberships and invitations. Existing resources keep their
            original owner and become owner-only again.
          </p>
          <Button variant="danger" onClick={() => void handleDelete()} disabled={deleting}>
            {deleting ? 'Deleting…' : 'Delete organization'}
          </Button>
        </section>
      ) : null}
    </div>
  );
}
