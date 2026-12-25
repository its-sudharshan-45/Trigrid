import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  apiError,
  authenticate,
  axiosResponse,
  createdWorkflowEnvelope,
  currentPath,
  renderAppAt,
  resetAuthState,
  TEST_WORKFLOW_ID,
  workflowListEnvelope,
  workflowSummary,
} from '../../../test/testUtils';

const CREATED_WEBHOOK_URL = 'https://api.trigrid.test/api/webhooks/wh_123';

const originalClipboardDescriptor = Object.getOwnPropertyDescriptor(navigator, 'clipboard');

function stubClipboard(value: unknown) {
  Object.defineProperty(navigator, 'clipboard', {
    configurable: true,
    value,
  });
}

function submitCreateDialog() {
  const dialog = screen.getByRole('dialog', { name: 'Create workflow' });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Create workflow' }));
}

describe('WorkflowsPage', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
    if (originalClipboardDescriptor === undefined) {
      Reflect.deleteProperty(navigator, 'clipboard');
    } else {
      Object.defineProperty(navigator, 'clipboard', originalClipboardDescriptor);
    }
  });

  it('renders workflow rows with status badges, trigger labels, and versions', async () => {
    authenticate();
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse(
        workflowListEnvelope([
          workflowSummary(),
          workflowSummary({
            id: '33333333-3333-4333-8333-333333333333',
            name: 'Nightly cleanup',
            description: 'Removes stale records',
            status: 'DRAFT',
            triggerType: 'SCHEDULE',
            latestVersion: 1,
          }),
          workflowSummary({
            id: '44444444-4444-4444-8444-444444444444',
            name: 'Paused sync',
            status: 'INACTIVE',
            triggerType: 'MANUAL',
            latestVersion: 4,
          }),
        ]),
      ),
    );

    renderAppAt('/workflows');

    expect(await screen.findByRole('heading', { name: 'Workflows' })).toBeInTheDocument();
    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();
    expect(
      screen.getByRole('link', { name: 'Customer onboarding' }),
    ).toHaveAttribute('href', `/workflows/${TEST_WORKFLOW_ID}/editor`);
    expect(getSpy).toHaveBeenCalledWith('/workflows', { params: { page: 0, size: 10 } });

    const table = screen.getByRole('table');
    expect(within(table).getByText('Active')).toBeInTheDocument();
    expect(within(table).getByText('Draft')).toBeInTheDocument();
    expect(within(table).getByText('Inactive')).toBeInTheDocument();
    expect(within(table).getByText('Webhook')).toBeInTheDocument();
    expect(within(table).getByText('Schedule')).toBeInTheDocument();
    expect(within(table).getByText('Manual')).toBeInTheDocument();
    expect(within(table).getByText('v2')).toBeInTheDocument();
    expect(within(table).getByText('v4')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Workflows' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });

  it('debounces search and sends the status filter with the next request', async () => {
    authenticate();
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValue(axiosResponse(workflowListEnvelope([workflowSummary()])));

    renderAppAt('/workflows');
    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Search workflows'), {
      target: { value: '  customer  ' },
    });

    await waitFor(
      () => {
        expect(getSpy).toHaveBeenLastCalledWith('/workflows', {
          params: { page: 0, size: 10, q: 'customer' },
        });
      },
      { timeout: 2000 },
    );

    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'ACTIVE' } });

    await waitFor(() => {
      expect(getSpy).toHaveBeenLastCalledWith('/workflows', {
        params: { page: 0, size: 10, q: 'customer', status: 'ACTIVE' },
      });
    });
  });

  it('paginates through workflow pages', async () => {
    authenticate();
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(
        axiosResponse(
          workflowListEnvelope([workflowSummary()], {
            page: 0,
            size: 10,
            totalElements: 15,
            totalPages: 2,
          }),
        ),
      )
      .mockResolvedValueOnce(
        axiosResponse(
          workflowListEnvelope([workflowSummary({ name: 'Second page workflow' })], {
            page: 1,
            size: 10,
            totalElements: 15,
            totalPages: 2,
          }),
        ),
      );

    renderAppAt('/workflows');
    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));

    expect(await screen.findByText('Second page workflow')).toBeInTheDocument();
    expect(getSpy).toHaveBeenLastCalledWith('/workflows', { params: { page: 1, size: 10 } });
    expect(screen.getByText('Page 2 of 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
  });

  it('shows an empty state when the account has no workflows', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse(workflowListEnvelope([])),
    );

    renderAppAt('/workflows');

    expect(await screen.findByText('No workflows yet.')).toBeInTheDocument();
    expect(screen.getByText('Create your first workflow to get started.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Create workflow' })).toBeInTheDocument();
  });

  it('shows a readable error and retries the list request', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get')
      .mockRejectedValueOnce(
        apiError(500, { code: 'INTERNAL_ERROR', message: 'An unexpected error occurred.' }),
      )
      .mockResolvedValueOnce(axiosResponse(workflowListEnvelope([workflowSummary()])));

    renderAppAt('/workflows');

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong.');

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('Customer onboarding')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('validates the create form and definition JSON before calling the API', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockResolvedValue(axiosResponse(workflowListEnvelope([])));
    const postSpy = vi.spyOn(apiClient, 'post');

    renderAppAt('/workflows');
    expect(await screen.findByText('No workflows yet.')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'New workflow' }));
    submitCreateDialog();

    expect(await screen.findByText('Name is required.')).toBeInTheDocument();
    expect(postSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText('Name'), {
      target: { value: 'Customer onboarding' },
    });
    fireEvent.change(screen.getByLabelText('Definition JSON'), {
      target: { value: '{ not-json' },
    });
    submitCreateDialog();

    expect(await screen.findByRole('alert')).toHaveTextContent('Definition must be valid JSON.');
    expect(screen.getByLabelText('Definition JSON')).toHaveAttribute('aria-invalid', 'true');
    expect(postSpy).not.toHaveBeenCalled();
  });

  it('creates a workflow from the default definition and shows the one-time webhook URL', async () => {
    authenticate();
    const writeText = vi.fn((_text: string) => Promise.resolve());
    stubClipboard({ writeText });
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValue(axiosResponse(workflowListEnvelope([])));
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        createdWorkflowEnvelope({
          name: 'Customer onboarding',
          webhook: {
            url: CREATED_WEBHOOK_URL,
            tokenShownOnce: true,
          },
        }),
        201,
      ),
    );

    renderAppAt('/workflows');
    expect(await screen.findByText('No workflows yet.')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'New workflow' }));
    expect(
      screen.getByRole('dialog', { name: 'Create workflow' }),
    ).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Name'), {
      target: { value: '  Customer onboarding  ' },
    });
    fireEvent.change(screen.getByLabelText('Description'), {
      target: { value: '  Welcome new customers  ' },
    });
    submitCreateDialog();

    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith(
        '/workflows',
        expect.objectContaining({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          definition: expect.objectContaining({
            schemaVersion: 1,
            nodes: expect.any(Array),
            edges: expect.any(Array),
          }),
        }),
      );
    });

    expect(await screen.findByText(/shown only once/i)).toBeInTheDocument();
    expect(screen.getByText(CREATED_WEBHOOK_URL)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(getSpy).toHaveBeenCalledTimes(2);
    });

    fireEvent.click(screen.getByRole('button', { name: 'Copy webhook URL' }));

    await waitFor(() => {
      expect(writeText).toHaveBeenCalledWith(CREATED_WEBHOOK_URL);
    });
    expect(await screen.findByText('Copied to clipboard.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copied' })).toBeInTheDocument();
    expect(JSON.stringify(localStorage)).not.toContain(CREATED_WEBHOOK_URL);
    expect(JSON.stringify(sessionStorage)).not.toContain(CREATED_WEBHOOK_URL);

    cleanup();
    renderAppAt('/workflows');

    expect(await screen.findByText('No workflows yet.')).toBeInTheDocument();
    expect(screen.queryByText(CREATED_WEBHOOK_URL)).not.toBeInTheDocument();
  });

  it('maps a duplicate workflow name to a friendly dialog error', async () => {
    authenticate();
    vi.spyOn(apiClient, 'get').mockResolvedValue(axiosResponse(workflowListEnvelope([])));
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(409, {
        code: 'WORKFLOW_NAME_TAKEN',
        message: 'Workflow name is already in use.',
      }),
    );

    renderAppAt('/workflows');
    expect(await screen.findByText('No workflows yet.')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'New workflow' }));
    fireEvent.change(screen.getByLabelText('Name'), {
      target: { value: 'Customer onboarding' },
    });
    submitCreateDialog();

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'A workflow with this name already exists.',
    );
    expect(screen.getByRole('dialog', { name: 'Create workflow' })).toBeInTheDocument();
  });

  it('redirects unauthenticated visitors to login without requesting workflows', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValue(
      axiosResponse({ success: true, data: { enabled: false, supabaseUrl: null } }),
    );

    renderAppAt('/workflows');

    expect(
      await screen.findByRole('heading', { name: 'Sign in to Trigrid' }),
    ).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
    // Only the login page's Google sign-in config lookup may run; no workflow request.
    expect(getSpy.mock.calls.every(([url]) => String(url).includes('/auth/google/config'))).toBe(true);
  });
});
