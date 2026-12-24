import { cleanup, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  apiError,
  authenticate,
  axiosResponse,
  executionDetailEnvelope,
  executionLog,
  executionLogsEnvelope,
  executionStep,
  renderAppAt,
  resetAuthState,
  TEST_EXECUTION_ID,
} from '../../../test/testUtils';

function mockDetailAndLogs(detailOverrides: Parameters<typeof executionDetailEnvelope>[0] = {}) {
  return vi.spyOn(apiClient, 'get').mockImplementation(async (url: unknown) => {
    if (String(url).endsWith('/logs')) {
      return axiosResponse(executionLogsEnvelope([executionLog()])) as never;
    }
    return axiosResponse(executionDetailEnvelope(detailOverrides)) as never;
  });
}

describe('ExecutionDetailPage', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('renders steps, trigger payload, and logs with step node ids', async () => {
    authenticate();
    mockDetailAndLogs();

    renderAppAt(`/executions/${TEST_EXECUTION_ID}`);

    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();
    expect(screen.getByText('Success')).toBeInTheDocument();
    expect(screen.getByText('Log welcome')).toBeInTheDocument();
    expect(screen.getByText(/Hello ravi@example\.com/)).toBeInTheDocument();
    expect(screen.getAllByText(/ravi@example\.com/).length).toBeGreaterThan(0);
    expect(await screen.findByText(/completed successfully/)).toBeInTheDocument();
    expect(screen.getAllByText('log_1').length).toBeGreaterThanOrEqual(2);
  });

  it('renders skipped branch steps and failure details', async () => {
    authenticate();
    mockDetailAndLogs({
      status: 'FAILED',
      errorCode: 'ACTION_NOT_SUPPORTED',
      errorMessage: "Action type 'ACTION_DELAY' is not supported.",
      failedNodeId: 'delay_1',
      steps: [
        executionStep({
          nodeId: 'cond_1',
          nodeType: 'CONDITION',
          nodeName: 'VIP?',
          input: {},
          output: { result: false, branch: 'false' },
        }),
        executionStep({
          nodeId: 'log_true',
          nodeType: 'ACTION_LOG',
          nodeName: 'True branch',
          status: 'SKIPPED',
          input: undefined,
          output: undefined,
        }),
        executionStep({
          nodeId: 'delay_1',
          nodeType: 'ACTION_DELAY',
          nodeName: 'Delay',
          status: 'FAILED',
          errorCode: 'ACTION_NOT_SUPPORTED',
          errorMessage: "Action type 'ACTION_DELAY' is not supported.",
        }),
      ],
    } as never);

    renderAppAt(`/executions/${TEST_EXECUTION_ID}`);

    expect(await screen.findByText(/Execution failed/)).toHaveTextContent('ACTION_NOT_SUPPORTED');
    expect(screen.getByText('SKIPPED')).toBeInTheDocument();
    expect(screen.getByText('Delay')).toBeInTheDocument();
  });

  it('shows a friendly not-found error for unknown executions', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockRejectedValue(
      apiError(404, { code: 'EXECUTION_NOT_FOUND', message: 'Execution not found.' }),
    );

    renderAppAt(`/executions/${TEST_EXECUTION_ID}`);

    expect(await screen.findByRole('alert')).toHaveTextContent(/could not be found/i);
  });
});
