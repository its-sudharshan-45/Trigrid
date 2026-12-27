import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { axiosResponse } from '../../../test/testUtils';
import {
  disconnectConnectedAccount,
  listConnectedAccounts,
  listConnectors,
  startAuthorize,
  testConnectedAccount,
} from './connectorApi';

const ACCOUNT_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

function accountEnvelope() {
  return {
    success: true as const,
    data: {
      id: ACCOUNT_ID,
      provider: 'slack',
      displayName: 'gina',
      email: null,
      externalAccountId: 'T1:U1',
      externalTeamId: 'T1',
      status: 'CONNECTED',
      grantedScopes: 'channels:read,chat:write',
      accessExpiresAt: null,
      lastRefreshedAt: '2026-12-26T10:00:00Z',
      createdAt: '2026-12-26T10:00:00Z',
      updatedAt: '2026-12-26T10:00:00Z',
    },
    timestamp: '2026-12-26T10:00:00Z',
  };
}

describe('connectorApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists the connector directory without secrets', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: [
          {
            provider: 'google',
            displayName: 'Google Sheets',
            description: 'Sheets',
            monogram: 'GS',
            configured: true,
            pkceSupported: true,
            scopes: ['spreadsheets'],
            connectedAccountCount: 1,
            operations: [
              { id: 'READ_ROWS', label: 'Read rows', description: '', readOnly: true, fields: [] },
            ],
          },
        ],
      }),
    );
    const result = await listConnectors();
    expect(getSpy).toHaveBeenCalledWith('/connectors');
    expect(result[0]?.provider).toBe('google');
    expect(JSON.stringify(result)).not.toContain('clientSecret');
  });

  it('starts authorize and returns only the authorization URL', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          authorizationUrl: 'https://accounts.google.com/o/oauth2/v2/auth?state=x',
          expiresAt: '2026-12-26T10:10:00Z',
        },
      }),
    );
    const result = await startAuthorize('google');
    expect(postSpy).toHaveBeenCalledWith('/connectors/google/authorize');
    expect(result.authorizationUrl).toContain('accounts.google.com');
  });

  it('lists accounts and never sees token fields', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ ...accountEnvelope(), data: [accountEnvelope().data] }),
    );
    const accounts = await listConnectedAccounts('slack');
    expect(accounts[0]?.status).toBe('CONNECTED');
    const serialized = JSON.stringify(accounts);
    expect(serialized).not.toContain('accessToken');
    expect(serialized).not.toContain('refreshToken');
    expect(serialized).not.toContain('xoxb');
  });

  it('tests and disconnects an account', async () => {
    const postSpy = vi
      .spyOn(apiClient, 'post')
      .mockResolvedValueOnce(axiosResponse(accountEnvelope()));
    const tested = await testConnectedAccount(ACCOUNT_ID);
    expect(postSpy).toHaveBeenCalledWith(`/connected-accounts/${ACCOUNT_ID}/test`);
    expect(tested.id).toBe(ACCOUNT_ID);

    const deleteSpy = vi
      .spyOn(apiClient, 'delete')
      .mockResolvedValueOnce(axiosResponse(undefined, 204));
    await disconnectConnectedAccount(ACCOUNT_ID);
    expect(deleteSpy).toHaveBeenCalledWith(`/connected-accounts/${ACCOUNT_ID}`);
  });

  it('rejects malformed account payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [{ id: 'not-an-account' }] }),
    );
    await expect(listConnectedAccounts()).rejects.toThrow();
  });
});
