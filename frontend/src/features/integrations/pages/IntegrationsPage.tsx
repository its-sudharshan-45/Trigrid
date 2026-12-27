import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { CheckboxField } from '../../../components/ui/CheckboxField';
import { NumberField } from '../../../components/ui/NumberField';
import { SelectField } from '../../../components/ui/SelectField';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import {
  ApplicationConnectorsSection,
  OAuthCallbackBanner,
} from '../../connectors/components/ApplicationConnectorsSection';
import {
  activateIntegration,
  createIntegration,
  deactivateIntegration,
  deleteIntegration,
  listIntegrationProviders,
  listIntegrationRequests,
  listIntegrations,
  testIntegration,
  updateIntegration,
} from '../api/integrationApi';
import type {
  Integration,
  IntegrationProvider,
  IntegrationRequest,
  IntegrationType,
} from '../api/integrationApi';

const FALLBACK_PROVIDERS: IntegrationProvider[] = [
  {
    type: 'SMTP',
    displayName: 'SMTP',
    description: 'Send email through an SMTP server.',
    authTypes: ['SMTP_PASSWORD'],
    requiresSecret: true,
    fields: [
      { name: 'host', label: 'Host', kind: 'text', required: true, hint: '' },
      { name: 'port', label: 'Port', kind: 'number', required: true, hint: '' },
      { name: 'startTls', label: 'Use STARTTLS', kind: 'boolean', required: false, hint: '' },
      { name: 'username', label: 'Username', kind: 'text', required: false, hint: '' },
      { name: 'fromAddress', label: 'From address', kind: 'text', required: true, hint: '' },
      { name: 'fromName', label: 'From name', kind: 'text', required: false, hint: '' },
    ],
  },
  {
    type: 'HTTP_API',
    displayName: 'HTTP API',
    description: 'Call an external HTTP API.',
    authTypes: ['BEARER', 'API_KEY', 'NONE'],
    requiresSecret: true,
    fields: [
      { name: 'baseUrl', label: 'Base URL', kind: 'url', required: true, hint: '' },
      { name: 'authType', label: 'Authentication', kind: 'select', required: false, hint: '' },
      { name: 'apiKeyHeader', label: 'API key header', kind: 'text', required: false, hint: '' },
    ],
  },
];

const DEFAULT_FIELD_VALUES: Record<string, string> = {
  host: '',
  port: '587',
  startTls: 'true',
  username: '',
  fromAddress: '',
  fromName: '',
  baseUrl: '',
  authType: 'BEARER',
  apiKeyHeader: '',
};

function defaultsFor(provider: IntegrationProvider | undefined): Record<string, string> {
  const values: Record<string, string> = { ...DEFAULT_FIELD_VALUES };
  if (provider) {
    for (const field of provider.fields) {
      if (!(field.name in values)) {
        values[field.name] = field.kind === 'boolean' ? 'false' : '';
      }
    }
  }
  return values;
}

function configToFieldValues(
  provider: IntegrationProvider | undefined,
  config: unknown,
): Record<string, string> {
  const values = defaultsFor(provider);
  if (typeof config === 'object' && config !== null && !Array.isArray(config)) {
    for (const [key, raw] of Object.entries(config as Record<string, unknown>)) {
      if (typeof raw === 'boolean') {
        values[key] = raw ? 'true' : 'false';
      } else if (raw !== null && raw !== undefined) {
        values[key] = String(raw);
      }
    }
  }
  return values;
}

export function IntegrationsPage() {
  const [items, setItems] = useState<Integration[]>([]);
  const [providers, setProviders] = useState<IntegrationProvider[]>(FALLBACK_PROVIDERS);
  const [requests, setRequests] = useState<IntegrationRequest[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);
  const [togglingId, setTogglingId] = useState<string | null>(null);

  const [editingId, setEditingId] = useState<string | null>(null);
  const [name, setName] = useState('');
  const [type, setType] = useState<IntegrationType>('SMTP');
  const [fieldValues, setFieldValues] = useState<Record<string, string>>(() =>
    defaultsFor(FALLBACK_PROVIDERS[0]),
  );
  const [secret, setSecret] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const provider = providers.find((item) => item.type === type) ?? providers[0];
  const isEditing = editingId !== null;

  const refreshRequests = () => {
    listIntegrationRequests({ page: 0, size: 20 })
      .then(setRequests)
      .catch(() => setRequests([]));
  };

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
        if (active) {
          setItems([]);
          setError(extractApiError(requestError).message);
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });
    listIntegrationProviders()
      .then((result) => {
        if (active && result.length > 0) {
          setProviders(result);
          setFieldValues((current) => ({ ...defaultsFor(result[0]), ...current }));
        }
      })
      .catch(() => undefined);
    refreshRequests();
    return () => {
      active = false;
    };
  }, []);

  function handleTypeChange(value: IntegrationType) {
    setType(value);
    setFieldValues(defaultsFor(providers.find((item) => item.type === value)));
    setFormError(null);
  }

  function startEdit(integration: Integration) {
    const editProvider = providers.find((item) => item.type === integration.type);
    setEditingId(integration.id);
    setName(integration.name);
    setType(integration.type);
    setFieldValues(configToFieldValues(editProvider, integration.config));
    setSecret('');
    setFormError(null);
    setNotice(null);
  }

  function cancelEdit() {
    setEditingId(null);
    setName('');
    setSecret('');
    setType('SMTP');
    setFieldValues(defaultsFor(providers[0]));
    setFormError(null);
  }

  function buildConfig(): Record<string, unknown> | null {
    const config: Record<string, unknown> = {};
    for (const field of provider?.fields ?? []) {
      const raw = fieldValues[field.name] ?? '';
      if (field.kind === 'boolean') {
        config[field.name] = raw === 'true';
      } else if (field.kind === 'number') {
        const numeric = Number(raw);
        if (raw.trim() === '' || Number.isNaN(numeric)) {
          setFormError(`${field.label} must be a number.`);
          return null;
        }
        config[field.name] = numeric;
      } else if (raw.trim() === '') {
        if (field.required) {
          setFormError(`${field.label} is required.`);
          return null;
        }
      } else {
        config[field.name] = raw.trim();
      }
    }
    return config;
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setFormError(null);
    setNotice(null);
    setError(null);

    if (name.trim() === '') {
      setFormError('Name is required.');
      return;
    }
    const config = buildConfig();
    if (config === null) {
      return;
    }
    const needsSecret =
      provider?.requiresSecret === true &&
      !(type === 'HTTP_API' && fieldValues.authType === 'NONE');
    if (!isEditing && needsSecret && secret === '') {
      setFormError('Secret is required for this integration type.');
      return;
    }

    setSaving(true);
    try {
      const input = {
        name: name.trim(),
        type,
        config,
        ...(secret !== '' ? { secret } : {}),
      };
      if (isEditing) {
        const updated = await updateIntegration(editingId, input);
        setItems((current) =>
          current.map((item) => (item.id === updated.id ? updated : item)),
        );
        setNotice(`Integration "${updated.name}" updated.`);
      } else {
        const created = await createIntegration(input);
        setItems((current) => [created, ...current]);
        setNotice(`Integration "${created.name}" created.`);
      }
      cancelEdit();
      refreshRequests();
    } catch (requestError: unknown) {
      setFormError(extractApiError(requestError).message);
    } finally {
      setSaving(false);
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

  async function handleTest(integration: Integration) {
    setTestingId(integration.id);
    setError(null);
    setNotice(null);
    try {
      const result = await testIntegration(integration.id);
      setItems((current) =>
        current.map((item) =>
          item.id === result.integrationId
            ? { ...item, status: result.ok ? 'ACTIVE' : item.status, lastTestedAt: result.testedAt }
            : item,
        ),
      );
      setNotice(
        result.ok
          ? `Connection to "${integration.name}" succeeded${result.statusCode ? ` (HTTP ${result.statusCode})` : ''} in ${result.latencyMs ?? '?'} ms.`
          : `Connection to "${integration.name}" failed${result.errorCode ? `: ${result.errorCode}` : ''}.`,
      );
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setTestingId(null);
      refreshRequests();
    }
  }

  async function handleToggle(integration: Integration) {
    setTogglingId(integration.id);
    setError(null);
    setNotice(null);
    try {
      const updated =
        integration.status === 'ACTIVE'
          ? await deactivateIntegration(integration.id)
          : await activateIntegration(integration.id);
      setItems((current) => current.map((item) => (item.id === updated.id ? updated : item)));
      setNotice(
        `Integration "${updated.name}" ${updated.status === 'ACTIVE' ? 'activated' : 'deactivated'}.`,
      );
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setTogglingId(null);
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
      <OAuthCallbackBanner />
      <ApplicationConnectorsSection onNotice={setNotice} />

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
                    {integration.lastTestedAt ? ` · tested ${integration.lastTestedAt}` : ''}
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
                  <div className="flex flex-wrap items-center gap-2">
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={testingId === integration.id}
                      onClick={() => {
                        void handleTest(integration);
                      }}
                    >
                      {testingId === integration.id ? 'Testing...' : 'Test'}
                    </Button>
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={togglingId === integration.id}
                      onClick={() => {
                        void handleToggle(integration);
                      }}
                    >
                      {integration.status === 'ACTIVE' ? 'Deactivate' : 'Activate'}
                    </Button>
                    <Button variant="secondary" size="sm" onClick={() => startEdit(integration)}>
                      Edit
                    </Button>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => setConfirmDeleteId(integration.id)}
                    >
                      Delete
                    </Button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="rounded-xl border border-slate-800 bg-slate-900/50 p-5">
        <h2 className="text-base font-semibold text-white">
          {isEditing ? 'Edit integration' : 'Create integration'}
        </h2>
        <form className="mt-4 space-y-4" onSubmit={(event) => void handleSubmit(event)}>
          {formError !== null ? <Alert tone="error">{formError}</Alert> : null}
          <TextField
            label="Name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="Company SMTP"
            autoComplete="off"
          />
          <SelectField
            label="Type"
            options={providers.map((item) => ({ value: item.type, label: item.displayName }))}
            value={type}
            disabled={isEditing}
            onChange={(event) => handleTypeChange(event.target.value as IntegrationType)}
          />
          {provider !== undefined ? (
            <p className="text-xs text-slate-400">{provider.description}</p>
          ) : null}
          {(provider?.fields ?? []).map((field) => {
            const value = fieldValues[field.name] ?? '';
            if (field.kind === 'boolean') {
              return (
                <CheckboxField
                  key={field.name}
                  label={field.label}
                  checked={value === 'true'}
                  onChange={(event) =>
                    setFieldValues((current) => ({
                      ...current,
                      [field.name]: event.target.checked ? 'true' : 'false',
                    }))
                  }
                  hint={field.hint || undefined}
                />
              );
            }
            if (field.kind === 'number') {
              return (
                <NumberField
                  key={field.name}
                  label={field.label}
                  value={value === '' ? undefined : Number(value)}
                  onValueChange={(numeric) =>
                    setFieldValues((current) => ({
                      ...current,
                      [field.name]: numeric === undefined ? '' : String(numeric),
                    }))
                  }
                  step={1}
                  integer
                  hint={field.hint || undefined}
                />
              );
            }
            if (field.kind === 'select' && type === 'HTTP_API' && field.name === 'authType') {
              return (
                <SelectField
                  key={field.name}
                  label={field.label}
                  options={(provider?.authTypes ?? []).map((authType) => ({
                    value: authType,
                    label: authType,
                  }))}
                  value={value || 'BEARER'}
                  onChange={(event) =>
                    setFieldValues((current) => ({ ...current, [field.name]: event.target.value }))
                  }
                  hint={field.hint || undefined}
                />
              );
            }
            return (
              <TextField
                key={field.name}
                label={field.label}
                value={value}
                onChange={(event) =>
                  setFieldValues((current) => ({ ...current, [field.name]: event.target.value }))
                }
                placeholder={field.hint || undefined}
                autoComplete="off"
              />
            );
          })}
          <TextField
            label={isEditing ? 'Secret (leave blank to keep)' : 'Secret (write-only)'}
            type="password"
            value={secret}
            onChange={(event) => setSecret(event.target.value)}
            placeholder={type === 'HTTP_API' ? 'Leave empty for auth type NONE' : 'SMTP password'}
            autoComplete="off"
            hint="Stored encrypted and never shown again."
          />
          <div className="flex gap-2">
            <Button type="submit" disabled={saving}>
              {saving ? 'Saving...' : isEditing ? 'Save changes' : 'Create integration'}
            </Button>
            {isEditing ? (
              <Button type="button" variant="secondary" onClick={cancelEdit}>
                Cancel edit
              </Button>
            ) : null}
          </div>
        </form>
      </section>

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Recent integration requests</h2>
        {requests.length === 0 ? (
          <p className="text-sm text-slate-400">No requests recorded yet.</p>
        ) : (
          <div className="overflow-x-auto rounded-xl border border-slate-800 bg-slate-900/50">
            <table className="w-full min-w-[760px] text-left text-sm">
              <thead>
                <tr className="border-b border-slate-800 text-xs uppercase tracking-wide text-slate-500">
                  <th scope="col" className="px-4 py-3 font-medium">Direction</th>
                  <th scope="col" className="px-4 py-3 font-medium">Request</th>
                  <th scope="col" className="px-4 py-3 font-medium">Status</th>
                  <th scope="col" className="px-4 py-3 font-medium">Execution</th>
                  <th scope="col" className="px-4 py-3 font-medium">When</th>
                </tr>
              </thead>
              <tbody>
                {requests.map((request) => (
                  <tr key={request.id} className="border-b border-slate-800/70 last:border-b-0">
                    <td className="px-4 py-3 text-slate-300">
                      {request.direction} · {request.kind}
                    </td>
                    <td className="px-4 py-3 text-slate-300">
                      {[request.method, request.url].filter(Boolean).join(' ') || '—'}
                      {!request.success && request.errorCode ? (
                        <span className="block text-xs text-rose-400">{request.errorCode}</span>
                      ) : null}
                    </td>
                    <td className="px-4 py-3 text-slate-300">
                      {request.statusCode ?? (request.success ? 'OK' : 'Failed')}
                      {request.duplicate ? ' (duplicate)' : ''}
                    </td>
                    <td className="px-4 py-3">
                      {request.executionId ? (
                        <Link
                          to={`/executions/${request.executionId}`}
                          className="text-cyan-300 underline-offset-4 hover:underline"
                        >
                          View
                        </Link>
                      ) : (
                        '—'
                      )}
                    </td>
                    <td className="px-4 py-3 text-slate-400">{request.createdAt ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  );
}
