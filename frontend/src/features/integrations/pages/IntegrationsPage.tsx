import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import { createIntegration, deleteIntegration, listIntegrations } from '../api/integrationApi';
import type { Integration, IntegrationType } from '../api/integrationApi';

const CONFIG_TEMPLATES: Record<IntegrationType, string> = {
  SMTP: JSON.stringify(
    {
      host: 'smtp.example.com',
      port: 587,
      startTls: true,
      username: 'no-reply@example.com',
      fromAddress: 'no-reply@example.com',
      fromName: 'Trigrid',
    },
    null,
    2,
  ),
  HTTP_API: JSON.stringify(
    {
      baseUrl: 'https://api.example.com',
      authType: 'BEARER',
    },
    null,
    2,
  ),
};

export function IntegrationsPage() {
  const [items, setItems] = useState<Integration[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);

  const [name, setName] = useState('');
  const [type, setType] = useState<IntegrationType>('SMTP');
  const [configText, setConfigText] = useState(CONFIG_TEMPLATES.SMTP);
  const [secret, setSecret] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);
    listIntegrations()
      .then((result) => {
        if (active) {
          setItems(result);
        }
      })
      .catch((requestError: unknown) => {
        if (!active) {
          return;
        }
        setItems([]);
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
  }, []);

  function handleTypeChange(value: IntegrationType) {
    setType(value);
    setConfigText(CONFIG_TEMPLATES[value]);
    setFormError(null);
  }

  async function handleCreate(event: FormEvent) {
    event.preventDefault();
    setFormError(null);
    setNotice(null);
    setError(null);

    if (name.trim() === '') {
      setFormError('Name is required.');
      return;
    }

    let config: Record<string, unknown>;
    try {
      const parsed: unknown = JSON.parse(configText);
      if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
        setFormError('Config must be a JSON object.');
        return;
      }
      config = parsed as Record<string, unknown>;
    } catch {
      setFormError('Config is not valid JSON.');
      return;
    }

    setCreating(true);
    try {
      const created = await createIntegration({
        name: name.trim(),
        type,
        config,
        ...(secret !== '' ? { secret } : {}),
      });
      setItems((current) => [created, ...current]);
      setName('');
      setSecret('');
      setNotice(`Integration "${created.name}" created.`);
    } catch (requestError: unknown) {
      setFormError(extractApiError(requestError).message);
    } finally {
      setCreating(false);
    }
  }

  async function handleDelete(integrationId: string) {
    setDeletingId(integrationId);
    setError(null);
    setNotice(null);
    try {
      await deleteIntegration(integrationId);
      setItems((current) => current.filter((item) => item.id !== integrationId));
      setConfirmDeleteId(null);
      setNotice('Integration deleted.');
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setDeletingId(null);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-semibold text-white">Integrations</h1>
        <p className="mt-1 text-sm text-slate-400">
          Connect external services used by workflow actions. Secrets are write-only and are
          stored encrypted.
        </p>
      </div>

      {error !== null ? <Alert tone="error">{error}</Alert> : null}
      {notice !== null ? <Alert tone="success">{notice}</Alert> : null}

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Your integrations</h2>
        {loading && items.length === 0 ? (
          <p className="text-sm text-slate-400">Loading integrations...</p>
        ) : items.length === 0 ? (
          <div className="rounded-xl border border-slate-800 bg-slate-900/50 px-6 py-10 text-center">
            <p className="text-sm font-medium text-white">No integrations yet</p>
            <p className="mt-1 text-sm text-slate-400">
              Create an SMTP or HTTP API integration below to use it in workflow actions.
            </p>
          </div>
        ) : (
          <ul className="space-y-3">
            {items.map((integration) => (
              <li
                key={integration.id}
                className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/50 px-4 py-3"
              >
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-white">{integration.name}</p>
                  <p className="text-xs text-slate-400">
                    {integration.type} · {integration.status} ·{' '}
                    {integration.hasSecret ? 'secret stored' : 'no secret'}
                  </p>
                </div>
                {confirmDeleteId === integration.id ? (
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-300">Delete this integration?</span>
                    <Button
                      variant="danger"
                      size="sm"
                      disabled={deletingId === integration.id}
                      onClick={() => {
                        void handleDelete(integration.id);
                      }}
                    >
                      {deletingId === integration.id ? 'Deleting...' : 'Confirm delete'}
                    </Button>
                    <Button variant="secondary" size="sm" onClick={() => setConfirmDeleteId(null)}>
                      Cancel
                    </Button>
                  </div>
                ) : (
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => setConfirmDeleteId(integration.id)}
                  >
                    Delete
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="rounded-xl border border-slate-800 bg-slate-900/50 p-5">
        <h2 className="text-base font-semibold text-white">Create integration</h2>
        <form className="mt-4 space-y-4" onSubmit={(event) => void handleCreate(event)}>
          {formError !== null ? <Alert tone="error">{formError}</Alert> : null}
          <TextField
            label="Name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="Company SMTP"
            autoComplete="off"
          />
          <div className="space-y-1.5">
            <label htmlFor="integration-type" className="block text-sm font-medium text-slate-200">
              Type
            </label>
            <select
              id="integration-type"
              value={type}
              onChange={(event) => handleTypeChange(event.target.value as IntegrationType)}
              className="block w-full rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2.5 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
            >
              <option value="SMTP">SMTP</option>
              <option value="HTTP_API">HTTP API</option>
            </select>
          </div>
          <div className="space-y-1.5">
            <label htmlFor="integration-config" className="block text-sm font-medium text-slate-200">
              Config (JSON)
            </label>
            <textarea
              id="integration-config"
              value={configText}
              onChange={(event) => setConfigText(event.target.value)}
              rows={8}
              spellCheck={false}
              className="block w-full rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2.5 font-mono text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
            />
            <p className="text-xs text-slate-400">
              Non-secret settings only. Put passwords and tokens in the secret field, never here.
            </p>
          </div>
          <TextField
            label="Secret (write-only)"
            type="password"
            value={secret}
            onChange={(event) => setSecret(event.target.value)}
            placeholder={type === 'HTTP_API' ? 'Leave empty for auth type NONE' : 'SMTP password'}
            autoComplete="off"
            hint="Stored encrypted and never shown again."
          />
          <Button type="submit" disabled={creating}>
            {creating ? 'Creating...' : 'Create integration'}
          </Button>
        </form>
      </section>
    </div>
  );
}
