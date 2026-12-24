import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  apiError,
  authenticate,
  axiosResponse,
  executionListEnvelope,
  executionSummary,
  resetAuthState,
  TEST_EXECUTION_ID,
} from '../../../test/testUtils';
import { renderAppAt } from '../../../test/testUtils';

describe('ExecutionsPage', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('renders execution rows with workflow, status, and trigger type', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockResolvedValue(
      axiosResponse(
        executionListEnvelope([
          executionSummary(),
          executionSummary({
            id: '77777777-7777-4777-8777-777777777777',
            workflowName: 'Nightly cleanup',
            status: 'FAILED',
            triggerType: 'SCHEDULE',
            errorCode: 'SMTP_UNAVAILABLE',
            failedNodeId: 'email_1',
          }),
        ]),
      ),
    );

    renderAppAt('/executions');

    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();
    expect(screen.getByText('Nightly cleanup')).toBeInTheDocument();
    expect(screen.getAllByText('Success').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Failed').length).toBeGreaterThan(0);
    expect(screen.getByText('SMTP_UNAVAILABLE')).toBeInTheDocument();
    const link = screen.getByRole('link', { name: 'Customer onboarding' });
    expect(link).toHaveAttribute('href', `/executions/${TEST_EXECUTION_ID}`);
  });

  it('shows an empty state when there are no executions', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockResolvedValue(axiosResponse(executionListEnvelope([])));

    renderAppAt('/executions');

    expect(await screen.findByText('No executions yet')).toBeInTheDocument();
  });

  it('shows a friendly error when loading fails', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockRejectedValue(
      apiError(500, { code: 'INTERNAL_ERROR', message: 'An unexpected error occurred.' }),
    );

    renderAppAt('/executions');

    expect(await screen.findByRole('alert')).toHaveTextContent(/something went wrong/i);
  });

  it('refetches with the selected status filter', async () => {
    authenticate();
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValue(axiosResponse(executionListEnvelope([executionSummary()])));

    renderAppAt('/executions');
    await screen.findByText('Customer onboarding');

    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'FAILED' } });

    await waitFor(() => {
      expect(getSpy).toHaveBeenCalledWith('/executions', {
        params: { page: 0, size: 20, status: 'FAILED' },
      });
    });
  });
});
