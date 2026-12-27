import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { extractApiError } from '../../../lib/apiErrors';
import {
  disconnectConnectedAccount,
  listConnectors,
  listConnectedAccounts,
  startAuthorize,
  testConnectedAccount,
} from '../api/connectorApi';
import type { ConnectedAccount, ConnectorDirectoryEntry } from '../api/connectorApi';

/** Phase 8: outcome banner after the backend OAuth callback redirect. */
export function OAuthCallbackBanner() {
  const [params, setParams] = useSearchParams();
  const oauth = params.get('oauth');
  const provider = params.get('provider');

  if (oauth !== 'success' && oauth !== 'error') return null;

  const dismiss = () => {
    const next = new URLSearchParams(params);
    next.delete('oauth');
    next.delete('provider');
    next.delete('error');
    setParams(next, { replace: true });
  };

  return (
    <Alert tone={oauth === 'success' ? 'success' : 'error'}>
      <span className="flex flex-wrap items-center gap-3">
        {oauth === 'success'
          ? `Application connected${provider ? ` (${provider})` : ''}. You can now use it in workflows.`
          : 'Connection was not completed. Please try connecting again.'}
        <Button variant="secondary" size="sm" onClick={dismiss}>
          Dismiss
        </Button>
      </span>
    </Alert>
  );
}

/** Phase 8: application directory + connected accounts on the Integrations page. */
export function ApplicationConnectorsSection({
  onNotice,
}: {
  onNotice?: (message: string) => void;
}) {
  const [directory, setDirectory] = useState<ConnectorDirectoryEntry[]>([]);
  const [accounts, setAccounts] = useState<ConnectedAccount[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [connecting, setConnecting] = useState<string | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);
  const [disconnectingId, setDisconnectingId] = useState<string | null>(null);
  const [confirmDisconnectId, setConfirmDisconnectId] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const [dir, accts] = await Promise.all([listConnectors(), listConnectedAccounts()]);
      setDirectory(dir);
      setAccounts(accts);
      setError(null);
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  async function handleConnect(provider: string) {
    setConnecting(provider);
    setError(null);
    try {
      const result = await startAuthorize(provider);
      window.location.assign(result.authorizationUrl);
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
      setConnecting(null);
    }
  }

  async function handleReconnect(account: ConnectedAccount) {
    await handleConnect(account.provider);
  }

  async function handleTest(account: ConnectedAccount) {
    setTestingId(account.id);
    setError(null);
    try {
      const updated = await testConnectedAccount(account.id);
      setAccounts((current) =>
        current.map((item) => (item.id === updated.id ? updated : item)),
      );
      onNotice?.(`Connection to ${account.provider} account verified.`);
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setTestingId(null);
    }
  }

  async function handleDisconnect(account: ConnectedAccount) {
    setDisconnectingId(account.id);
    setError(null);
    try {
      await disconnectConnectedAccount(account.id);
      setAccounts((current) => current.filter((item) => item.id !== account.id));
      setConfirmDisconnectId(null);
      onNotice?.('Connected account disconnected.');
      void refresh();
    } catch (requestError: unknown) {
      setError(extractApiError(requestError).message);
    } finally {
      setDisconnectingId(null);
    }
  }

  return (
    <>
      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Applications</h2>
        {error !== null ? <Alert tone="error">{error}</Alert> : null}
        {loading && directory.length === 0 ? (
          <p className="text-sm text-slate-400">Loading applications...</p>
        ) : directory.length === 0 ? (
          <p className="text-sm text-slate-400">No applications available.</p>
        ) : (
          <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {directory.map((entry) => (
              <li
                key={entry.provider}
                className="rounded-xl border border-slate-800 bg-slate-900/50 px-4 py-4"
              >
                <div className="flex items-center gap-3">
                  <span
                    aria-hidden="true"
                    className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-cyan-500/15 text-sm font-bold text-cyan-300"
                  >
                    {entry.monogram}
                  </span>
                  <div className="min-w-0">
                    <p className="truncate text-sm font-semibold text-white">{entry.displayName}</p>
                    <p className="text-xs text-slate-400">
                      {entry.connectedAccountCount > 0
                        ? `${entry.connectedAccountCount} connected`
                        : entry.configured
                          ? 'Not connected'
                          : 'Not configured on server'}
                    </p>
                  </div>
                </div>
                <p className="mt-3 text-sm text-slate-400">{entry.description}</p>
                <div className="mt-4">
                  <Button
                    size="sm"
                    disabled={!entry.configured || connecting === entry.provider}
                    onClick={() => void handleConnect(entry.provider)}
                  >
                    {connecting === entry.provider
                      ? 'Connecting...'
                      : entry.connectedAccountCount > 0
                        ? 'Connect another account'
                        : 'Connect'}
                  </Button>
                  {!entry.configured ? (
                    <p className="mt-2 text-xs text-slate-500">
                      Ask an administrator to configure OAuth credentials for this provider.
                    </p>
                  ) : null}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="space-y-3">
        <h2 className="text-base font-semibold text-white">Connected accounts</h2>
        {accounts.length === 0 ? (
          <div className="rounded-xl border border-slate-800 bg-slate-900/50 px-6 py-8 text-center">
            <p className="text-sm text-slate-400">
              No connected application accounts yet. Use Connect above to authorize one.
            </p>
          </div>
        ) : (
          <ul className="space-y-3">
            {accounts.map((account) => (
              <li
                key={account.id}
                className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/50 px-4 py-3"
              >
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-white">
                    {account.email ?? account.displayName ?? account.externalAccountId}
                  </p>
                  <p className="text-xs text-slate-400">
                    {account.provider} · {account.status}
                    {account.externalTeamId ? ` · team ${account.externalTeamId}` : ''}
                    {account.grantedScopes ? ` · scopes: ${account.grantedScopes}` : ''}
                  </p>
                </div>
                {confirmDisconnectId === account.id ? (
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-300">Disconnect this account?</span>
                    <Button
                      variant="danger"
                      size="sm"
                      disabled={disconnectingId === account.id}
                      onClick={() => void handleDisconnect(account)}
                    >
                      {disconnectingId === account.id ? 'Disconnecting...' : 'Confirm disconnect'}
                    </Button>
                    <Button variant="secondary" size="sm" onClick={() => setConfirmDisconnectId(null)}>
                      Cancel
                    </Button>
                  </div>
                ) : (
                  <div className="flex flex-wrap items-center gap-2">
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={testingId === account.id}
                      onClick={() => void handleTest(account)}
                    >
                      {testingId === account.id ? 'Testing...' : 'Test'}
                    </Button>
                    {account.status !== 'CONNECTED' ? (
                      <Button size="sm" onClick={() => void handleReconnect(account)}>
                        Reconnect
                      </Button>
                    ) : null}
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => setConfirmDisconnectId(account.id)}
                    >
                      Disconnect
                    </Button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>
    </>
  );
}
