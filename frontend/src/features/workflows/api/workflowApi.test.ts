import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  axiosResponse,
  createdWorkflowEnvelope,
  workflowListEnvelope,
  workflowSummary,
} from '../../../test/testUtils';
import { createWorkflow, listWorkflows } from './workflowApi';

describe('workflowApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists workflows and forwards pagination, search, and filter params', async () => {
    const envelope = workflowListEnvelope([workflowSummary()], {
      page: 1,
      size: 10,
      totalElements: 12,
      totalPages: 2,
    });
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(axiosResponse(envelope));

    const result = await listWorkflows({ page: 1, size: 10, status: 'ACTIVE', q: 'customer' });

    expect(getSpy).toHaveBeenCalledWith('/workflows', {
      params: { page: 1, size: 10, status: 'ACTIVE', q: 'customer' },
    });
    expect(result.items).toEqual([workflowSummary()]);
    expect(result.pagination).toEqual({
      page: 1,
      size: 10,
      totalElements: 12,
      totalPages: 2,
    });
  });

  it('rejects malformed list payloads instead of trusting the envelope', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: [{ name: 'Missing id and status' }],
        pagination: { page: 0, size: 10, totalElements: 1, totalPages: 1 },
      }),
    );

    await expect(listWorkflows()).rejects.toThrow();
  });

  it('creates a workflow and parses the one-time webhook details', async () => {
    const envelope = createdWorkflowEnvelope({
      webhook: { url: 'https://api.trigrid.test/api/webhooks/wh_123', tokenShownOnce: true },
    });
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(axiosResponse(envelope, 201));

    const created = await createWorkflow({
      name: 'Customer onboarding',
      definition: { schemaVersion: 1 },
    });

    expect(postSpy).toHaveBeenCalledWith('/workflows', {
      name: 'Customer onboarding',
      definition: { schemaVersion: 1 },
    });
    expect(created.webhook).toEqual({
      url: 'https://api.trigrid.test/api/webhooks/wh_123',
      tokenShownOnce: true,
    });
  });

  it('accepts create responses without a webhook and rejects malformed payloads', async () => {
    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(createdWorkflowEnvelope(), 201),
    );

    const created = await createWorkflow({ name: 'Customer onboarding', definition: {} });
    expect(created.webhook).toBeUndefined();

    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({ success: true, data: { name: 'Missing id' } }, 201),
    );
    await expect(
      createWorkflow({ name: 'Customer onboarding', definition: {} }),
    ).rejects.toThrow();
  });
});
