import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { axiosResponse } from '../../../test/testUtils';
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
} from './integrationApi';

const INTEGRATION_ID = '66666666-6666-4666-8666-666666666666';

function integrationEnvelope(overrides: Record<string, unknown> = {}) {
  return {
    success: true as const,
    data: {
      id: INTEGRATION_ID,
      name: 'Company SMTP',
      type: 'SMTP',
      config: { host: 'smtp.example.com', port: 587 },
      hasSecret: true,
      status: 'ACTIVE',
      createdAt: '2026-12-19T10:00:00Z',
      updatedAt: '2026-12-19T10:00:00Z',
      ...overrides,
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}

describe('integrationApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists integrations', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(axiosResponse({ ...integrationEnvelope(), data: [integrationEnvelope().data] }));

    const result = await listIntegrations();

    expect(getSpy).toHaveBeenCalledWith('/integrations');
    expect(result[0]?.name).toBe('Company SMTP');
    expect(result[0]?.hasSecret).toBe(true);
  });

  it('creates an integration forwarding the write-only secret', async () => {
    const postSpy = vi
      .spyOn(apiClient, 'post')
      .mockResolvedValueOnce(axiosResponse(integrationEnvelope(), 201));

    const created = await createIntegration({
      name: 'Company SMTP',
      type: 'SMTP',
      config: { host: 'smtp.example.com', port: 587 },
      secret: 'smtp-password-here',
    });

    expect(postSpy).toHaveBeenCalledWith('/integrations', {
      name: 'Company SMTP',
      type: 'SMTP',
      config: { host: 'smtp.example.com', port: 587 },
      secret: 'smtp-password-here',
    });
    expect(created.id).toBe(INTEGRATION_ID);
    expect(JSON.stringify(created)).not.toContain('smtp-password-here');
  });

  it('updates an integration', async () => {
    const putSpy = vi
      .spyOn(apiClient, 'put')
      .mockResolvedValueOnce(axiosResponse(integrationEnvelope({ name: 'Renamed' })));

    const updated = await updateIntegration(INTEGRATION_ID, {
      name: 'Renamed',
      type: 'SMTP',
      config: { host: 'smtp.example.com', port: 587 },
    });

    expect(putSpy).toHaveBeenCalledWith(`/integrations/${INTEGRATION_ID}`, {
      name: 'Renamed',
      type: 'SMTP',
      config: { host: 'smtp.example.com', port: 587 },
    });
    expect(updated.name).toBe('Renamed');
  });

  it('deletes an integration', async () => {
    const deleteSpy = vi
      .spyOn(apiClient, 'delete')
      .mockResolvedValueOnce(axiosResponse(undefined, 204));

    await deleteIntegration(INTEGRATION_ID);

    expect(deleteSpy).toHaveBeenCalledWith(`/integrations/${INTEGRATION_ID}`);
  });

  it('lists providers, tests, toggles, and reads request history', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(
        axiosResponse({
          success: true,
          data: [
            {
              type: 'HTTP_API',
              displayName: 'HTTP API',
              description: 'Call an HTTP API.',
              authTypes: ['BEARER', 'NONE'],
              requiresSecret: true,
              fields: [{ name: 'baseUrl', label: 'Base URL', kind: 'url', required: true, hint: '' }],
            },
          ],
        }),
      )
      .mockResolvedValueOnce(
        axiosResponse({
          success: true,
          data: [
            {
              id: '77777777-7777-4777-8777-777777777777',
              direction: 'OUTBOUND',
              kind: 'OUTBOUND_WEBHOOK',
              executionId: '88888888-8888-4888-8888-888888888888',
              method: 'POST',
              url: 'https://93.184.216.34/hook',
              statusCode: 200,
              success: true,
              duplicate: false,
              attempt: 1,
            },
          ],
        }),
      );
    const postSpy = vi
      .spyOn(apiClient, 'post')
      .mockResolvedValueOnce(
        axiosResponse({
          success: true,
          data: {
            integrationId: INTEGRATION_ID,
            ok: true,
            statusCode: 200,
            latencyMs: 12,
            errorCode: null,
            testedAt: '2026-12-26T00:00:00Z',
          },
        }),
      )
      .mockResolvedValueOnce(axiosResponse(integrationEnvelope({ status: 'ACTIVE' })))
      .mockResolvedValueOnce(axiosResponse(integrationEnvelope({ status: 'DISABLED' })));

    const providers = await listIntegrationProviders();
    expect(getSpy).toHaveBeenCalledWith('/integrations/providers');
    expect(providers[0]?.displayName).toBe('HTTP API');

    const tested = await testIntegration(INTEGRATION_ID);
    expect(postSpy).toHaveBeenCalledWith(`/integrations/${INTEGRATION_ID}/test`);
    expect(tested.ok).toBe(true);

    const activated = await activateIntegration(INTEGRATION_ID);
    expect(postSpy).toHaveBeenCalledWith(`/integrations/${INTEGRATION_ID}/activate`);
    expect(activated.status).toBe('ACTIVE');

    const deactivated = await deactivateIntegration(INTEGRATION_ID);
    expect(postSpy).toHaveBeenCalledWith(`/integrations/${INTEGRATION_ID}/deactivate`);
    expect(deactivated.status).toBe('DISABLED');

    const requests = await listIntegrationRequests({ page: 0, size: 20 });
    expect(getSpy).toHaveBeenCalledWith('/integration-requests', { params: { page: 0, size: 20 } });
    expect(requests[0]?.kind).toBe('OUTBOUND_WEBHOOK');
    expect(JSON.stringify(requests)).not.toContain('tok-');
  });

  it('rejects malformed integration payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [{ name: 'missing fields' }] }),
    );

    await expect(listIntegrations()).rejects.toThrow();
  });
});
