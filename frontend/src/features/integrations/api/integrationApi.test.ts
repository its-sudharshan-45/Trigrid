import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { axiosResponse } from '../../../test/testUtils';
import {
  createIntegration,
  deleteIntegration,
  listIntegrations,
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

  it('rejects malformed integration payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [{ name: 'missing fields' }] }),
    );

    await expect(listIntegrations()).rejects.toThrow();
  });
});
