import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiError, resetAuthState, TEST_EXECUTION_ID } from '../../../test/testUtils';
import { RunWorkflowDialog } from './RunWorkflowDialog';

function renderDialog(props: {
  isDirty?: boolean;
  onRun?: (payload: unknown) => Promise<{ executionId: string; status: string; duplicate?: boolean }>;
  onClose?: () => void;
}) {
  const onRun =
    props.onRun ??
    vi.fn(async () => ({ executionId: TEST_EXECUTION_ID, status: 'PENDING', duplicate: false }));
  const onClose = props.onClose ?? vi.fn();
  render(
    <MemoryRouter>
      <RunWorkflowDialog isDirty={props.isDirty ?? false} onRun={onRun} onClose={onClose} />
    </MemoryRouter>,
  );
  return { onRun, onClose };
}

describe('RunWorkflowDialog', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('requires saving first when the editor is dirty', () => {
    renderDialog({ isDirty: true });

    expect(screen.getByText(/unsaved changes/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run workflow' })).toBeDisabled();
  });

  it('parses the JSON payload and starts the run', async () => {
    const { onRun } = renderDialog({});

    fireEvent.change(screen.getByLabelText(/Payload/), {
      target: { value: '{"email":"ravi@example.com"}' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Run workflow' }));

    await waitFor(() => {
      expect(onRun).toHaveBeenCalledWith({ email: 'ravi@example.com' });
    });
    const link = await screen.findByRole('link', { name: 'View execution' });
    expect(link).toHaveAttribute('href', `/executions/${TEST_EXECUTION_ID}`);
  });

  it('rejects invalid JSON without calling onRun', async () => {
    const { onRun } = renderDialog({});

    fireEvent.change(screen.getByLabelText(/Payload/), { target: { value: '{not json' } });
    fireEvent.click(screen.getByRole('button', { name: 'Run workflow' }));

    expect(await screen.findByText(/not valid JSON/i)).toBeInTheDocument();
    expect(onRun).not.toHaveBeenCalled();
  });

  it('shows a friendly error when the run request fails', async () => {
    const onRun = vi.fn(async () => {
      throw apiError(422, {
        code: 'WORKFLOW_INVALID',
        message: 'Workflow definition failed validation.',
        details: [{ nodeId: 'log_1', code: 'MISSING_FIELD', message: "'message' is required" }],
      });
    });
    renderDialog({ onRun });

    fireEvent.click(screen.getByRole('button', { name: 'Run workflow' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(/invalid.*nodes and connections/i);
  });
});
