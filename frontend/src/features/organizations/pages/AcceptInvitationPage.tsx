import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import { useAuthStore } from '../../../stores/authStore';
import { acceptInvitation, previewInvitation, rejectInvitation } from '../api/organizationApi';
import type { InvitationPreview } from '../api/organizationApi';

/** Invitation acceptance: token from the link (?token=) or pasted manually. Email must match the account. */
export function AcceptInvitationPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const user = useAuthStore((state) => state.user);

  const [token, setToken] = useState(searchParams.get('token') ?? '');
  const [preview, setPreview] = useState<InvitationPreview | null>(null);
  const [loadingPreview, setLoadingPreview] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function loadPreview(candidate: string) {
    if (!candidate.trim()) return;
    setLoadingPreview(true);
    setError(null);
    try {
      setPreview(await previewInvitation(candidate.trim()));
    } catch (err) {
      setPreview(null);
      setError(extractApiError(err).message);
    } finally {
      setLoadingPreview(false);
    }
  }

  useEffect(() => {
    const initial = searchParams.get('token') ?? '';
    if (initial) void loadPreview(initial);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function handlePreview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    await loadPreview(token);
  }

  async function handleAccept() {
    setBusy(true);
    setError(null);
    try {
      await acceptInvitation(token.trim());
      setSuccess('You joined the organization. Redirecting…');
      navigate('/organizations', { replace: true });
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setBusy(false);
    }
  }

  async function handleReject() {
    setBusy(true);
    setError(null);
    try {
      await rejectInvitation(token.trim());
      setSuccess('Invitation rejected.');
      setPreview(null);
      setToken('');
    } catch (err) {
      setError(extractApiError(err).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="mx-auto max-w-xl space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-white">Accept invitation</h1>
        <p className="mt-1 text-sm text-slate-400">
          The invitation email must match your signed-in account ({user?.email ?? 'not signed in'}).
        </p>
      </div>

      {error ? <Alert tone="error">{error}</Alert> : null}
      {success ? <Alert tone="success">{success}</Alert> : null}

      <form onSubmit={handlePreview} className="flex flex-wrap items-end gap-3">
        <div className="min-w-56 flex-1">
          <TextField
            label="Invitation token"
            value={token}
            onChange={(event) => setToken(event.target.value)}
            placeholder="Paste the token from your invitation link"
            autoComplete="off"
          />
        </div>
        <Button type="submit" variant="secondary" disabled={loadingPreview || token.trim() === ''}>
          {loadingPreview ? 'Checking…' : 'Preview'}
        </Button>
      </form>

      {preview ? (
        <div className="space-y-4 rounded-xl border border-slate-800 bg-slate-900/60 px-4 py-4">
          <p className="text-sm text-slate-200">
            You were invited to join <span className="font-semibold text-white">{preview.organizationName}</span> as{' '}
            <span className="font-semibold text-white">{preview.role}</span> (invitation for {preview.email},
            expires {new Date(preview.expiresAt).toLocaleDateString()}).
          </p>
          <div className="flex gap-2">
            <Button onClick={() => void handleAccept()} disabled={busy}>
              {busy ? 'Working…' : 'Accept invitation'}
            </Button>
            <Button variant="secondary" onClick={() => void handleReject()} disabled={busy}>
              Reject
            </Button>
          </div>
        </div>
      ) : (
        <Alert tone="info">
          Open the invitation link from your email, or paste its token above. Expired or reused links are rejected.
        </Alert>
      )}
    </div>
  );
}
