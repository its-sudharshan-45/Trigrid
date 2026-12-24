import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  axiosResponse,
  executionDetailEnvelope,
  executionListEnvelope,
  executionLog,
  executionLogsEnvelope,
  executionSummary,
  TEST_EXECUTION_ID,
  TEST_WORKFLOW_ID,
} from '../../../test/testUtils';
import {
  getExecution,
  listExecutionLogs,
  listExecutions,
  listWorkflowExecutions,
  runWorkflow,
} from './executionApi';

describe('executionApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists executions and forwards filters', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(axiosResponse(executionListEnvelope([executionSummary()])));

    const result = await listExecutions({ status: 'FAILED', page: 1, size: 20 });

    expect(getSpy).toHaveBeenCalledWith('/executions', {
      params: { status: 'FAILED', page: 1, size: 20 },
    });
    expect(result.items).toEqual([executionSummary()]);
    expect(result.pagination.totalElements).toBe(1);
  });

  it('lists executions for a single workflow', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(axiosResponse(executionListEnvelope([executionSummary()])));

    await listWorkflowExecutions(TEST_WORKFLOW_ID, { page: 0 });

    expect(getSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/executions`, {
      params: { page: 0 },
    });
  });

  it('fetches execution detail with steps', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(axiosResponse(executionDetailEnvelope()));

    const detail = await getExecution(TEST_EXECUTION_ID);

    expect(detail.status).toBe('SUCCESS');
    expect(detail.steps[0]?.nodeId).toBe('log_1');
  });

  it('rejects malformed detail payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: { id: 'not-a-uuid' } }),
    );

    await expect(getExecution(TEST_EXECUTION_ID)).rejects.toThrow();
  });

  it('lists logs with step node ids', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(axiosResponse(executionLogsEnvelope([executionLog()])));

    const result = await listExecutionLogs(TEST_EXECUTION_ID, { level: 'ERROR' });

    expect(getSpy).toHaveBeenCalledWith(`/executions/${TEST_EXECUTION_ID}/logs`, {
      params: { level: 'ERROR' },
    });
    expect(result.items[0]?.stepNodeId).toBe('log_1');
  });

  it('runs a workflow manually with the given payload', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        {
          success: true,
          data: { executionId: TEST_EXECUTION_ID, status: 'PENDING', duplicate: false },
          timestamp: '2026-12-19T10:00:00Z',
        },
        202,
      ),
    );

    const result = await runWorkflow(TEST_WORKFLOW_ID, { email: 'ravi@example.com' });

    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/run`, {
      payload: { email: 'ravi@example.com' },
    });
    expect(result.executionId).toBe(TEST_EXECUTION_ID);
  });

  it('runs a workflow without a payload field when none is given', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        {
          success: true,
          data: { executionId: TEST_EXECUTION_ID, status: 'PENDING' },
          timestamp: '2026-12-19T10:00:00Z',
        },
        202,
      ),
    );

    await runWorkflow(TEST_WORKFLOW_ID);

    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/run`, {});
  });
});
