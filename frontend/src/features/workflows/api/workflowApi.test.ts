import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  axiosResponse,
  createdWorkflowEnvelope,
  TEST_WORKFLOW_ID,
  workflowDetailEnvelope,
  workflowListEnvelope,
  workflowStatusEnvelope,
  workflowSummary,
} from '../../../test/testUtils';
import { DEFAULT_RETRY_POLICY } from '../../editor/constants/workflowDefaults';
import { SIMPLE_WORKFLOW_DEFINITION } from '../../../test/workflowFixtures';
import {
  activateWorkflow,
  createWorkflow,
  deactivateWorkflow,
  getWorkflow,
  listWorkflows,
  updateWorkflow,
} from './workflowApi';
import type { UpdateWorkflowInput } from './workflowApi';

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

  it('loads a workflow and normalizes its definition through the schema', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse(
        workflowDetailEnvelope({
          definition: {
            schemaVersion: 1,
            settings: {
              timeoutSeconds: 90,
              retryPolicy: DEFAULT_RETRY_POLICY,
            },
            nodes: SIMPLE_WORKFLOW_DEFINITION.nodes,
            edges: SIMPLE_WORKFLOW_DEFINITION.edges,
          },
        }),
      ),
    );

    const detail = await getWorkflow(TEST_WORKFLOW_ID);

    expect(getSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}`);
    expect(detail).toMatchObject({
      id: TEST_WORKFLOW_ID,
      name: 'Customer onboarding',
      status: 'ACTIVE',
      latestVersion: 2,
      activeVersion: 2,
    });
    expect(detail.definition.nodes).toEqual(SIMPLE_WORKFLOW_DEFINITION.nodes);
    expect(detail.definition.edges).toEqual(SIMPLE_WORKFLOW_DEFINITION.edges);

    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          id: TEST_WORKFLOW_ID,
          name: 'Customer onboarding',
          status: 'ACTIVE',
          latestVersion: 2,
          definition: {
            schemaVersion: 1,
            settings: { timeoutSeconds: 90 },
            nodes: [],
            edges: [],
          },
          createdAt: '2026-12-01T10:00:00Z',
          updatedAt: '2026-12-19T10:00:00Z',
        },
        timestamp: '2026-12-19T10:00:00Z',
      }),
    );

    const normalized = await getWorkflow(TEST_WORKFLOW_ID);
    expect(normalized.definition.settings).toEqual({
      timeoutSeconds: 90,
      retryPolicy: DEFAULT_RETRY_POLICY,
    });
  });

  it('rejects malformed workflow detail payloads and invalid definitions', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          id: TEST_WORKFLOW_ID,
          name: 'Customer onboarding',
          status: 'ACTIVE',
          latestVersion: 2,
          definition: { schemaVersion: 2, nodes: [], edges: [] },
          createdAt: '2026-12-01T10:00:00Z',
          updatedAt: '2026-12-19T10:00:00Z',
        },
        timestamp: '2026-12-19T10:00:00Z',
      }),
    );

    await expect(getWorkflow(TEST_WORKFLOW_ID)).rejects.toThrow();
  });

  it('saves a workflow with PUT and parses the updated summary', async () => {
    const summary = workflowSummary({
      name: 'Customer onboarding',
      description: 'Welcome new customers',
      status: 'DRAFT',
      latestVersion: 3,
    });
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: summary,
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );
    const input: UpdateWorkflowInput = {
      name: 'Customer onboarding',
      description: 'Welcome new customers',
      baseVersion: 2,
      definition: SIMPLE_WORKFLOW_DEFINITION,
    };

    const updated = await updateWorkflow(TEST_WORKFLOW_ID, input);

    expect(putSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}`, input);
    expect(updated).toEqual(summary);

    vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({ success: true, data: { name: 'Missing fields' } }),
    );
    await expect(updateWorkflow(TEST_WORKFLOW_ID, input)).rejects.toThrow();
  });

  it('activates a workflow with an optional version and parses the status response', async () => {
    const postSpy = vi
      .spyOn(apiClient, 'post')
      .mockResolvedValueOnce(
        axiosResponse(workflowStatusEnvelope({ status: 'ACTIVE', activeVersion: 3 })),
      );

    const latest = await activateWorkflow(TEST_WORKFLOW_ID);

    expect(postSpy).toHaveBeenNthCalledWith(
      1,
      `/workflows/${TEST_WORKFLOW_ID}/activate`,
      {},
    );
    expect(latest).toEqual({
      id: TEST_WORKFLOW_ID,
      status: 'ACTIVE',
      activeVersion: 3,
    });

    postSpy.mockResolvedValueOnce(
      axiosResponse(workflowStatusEnvelope({ status: 'ACTIVE', activeVersion: 2 })),
    );

    const versioned = await activateWorkflow(TEST_WORKFLOW_ID, 2);

    expect(postSpy).toHaveBeenNthCalledWith(
      2,
      `/workflows/${TEST_WORKFLOW_ID}/activate`,
      { version: 2 },
    );
    expect(versioned.activeVersion).toBe(2);

    postSpy.mockResolvedValueOnce(
      axiosResponse({ success: true, data: { id: 'not-a-uuid', status: 'ACTIVE' } }),
    );
    await expect(activateWorkflow(TEST_WORKFLOW_ID)).rejects.toThrow();
  });

  it('deactivates a workflow and accepts omitted or null activeVersion', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        workflowStatusEnvelope({ status: 'INACTIVE', activeVersion: null }),
      ),
    );

    const withNull = await deactivateWorkflow(TEST_WORKFLOW_ID);

    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/deactivate`);
    expect(withNull).toEqual({
      id: TEST_WORKFLOW_ID,
      status: 'INACTIVE',
      activeVersion: null,
    });

    postSpy.mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: { id: TEST_WORKFLOW_ID, status: 'INACTIVE' },
        timestamp: '2026-12-19T10:00:00Z',
      }),
    );

    const omitted = await deactivateWorkflow(TEST_WORKFLOW_ID);
    expect(omitted).toEqual({
      id: TEST_WORKFLOW_ID,
      status: 'INACTIVE',
    });

    postSpy.mockResolvedValueOnce(
      axiosResponse({ success: true, data: { id: TEST_WORKFLOW_ID, status: 'UNKNOWN' } }),
    );
    await expect(deactivateWorkflow(TEST_WORKFLOW_ID)).rejects.toThrow();
  });
});
