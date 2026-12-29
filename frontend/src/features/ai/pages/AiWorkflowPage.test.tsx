import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import {
  authenticate,
  axiosResponse,
  renderAppAt,
  resetAuthState,
  TEST_WORKFLOW_ID,
} from '../../../test/testUtils';

const GENERATED_DEFINITION = {
  schemaVersion: 1,
  settings: {
    timeoutSeconds: 300,
    retryPolicy: { maxRetries: 3, initialDelayMs: 5000, multiplier: 2, maxDelayMs: 60000, jitter: 0.1 },
  },
  nodes: [
    {
      id: 'trigger_1',
      type: 'TRIGGER_APP_EVENT',
      position: { x: 80, y: 80 },
      data: { label: 'User registered', config: { eventName: 'USER_REGISTERED' } },
    },
    {
      id: 'email_1',
      type: 'ACTION_SEND_EMAIL',
      position: { x: 360, y: 80 },
      data: {
        label: 'Welcome email',
        config: { integrationId: '', to: '{{trigger.body.email}}', subject: 'Welcome', body: 'Hi there' },
      },
    },
  ],
  edges: [{ id: 'edge_1', source: 'trigger_1', target: 'email_1' }],
};

describe('AiWorkflowPage', () => {
  beforeEach(() => {
    resetAuthState();
    authenticate();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  function mockAiEndpoints() {
    const getSpy = vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (String(url).includes('/ai/status')) {
        return axiosResponse({ success: true, data: { configured: true, model: 'test-model' } });
      }
      throw new Error(`Unexpected GET ${String(url)}`);
    });
    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (String(url).includes('/ai/workflows/generate')) {
        return axiosResponse({
          success: true,
          data: {
            name: 'Customer onboarding',
            description: 'Welcome flow',
            definition: GENERATED_DEFINITION,
            validation: {
              valid: false,
              errors: [{ nodeId: 'email_1', code: 'MISSING_FIELD', message: "'integrationId' is required", suggestion: 'Pick an integration' }],
            },
            missingCredentials: [
              { nodeId: 'email_1', kind: 'INTEGRATION', message: 'Email node needs an integration.' },
            ],
            unsupportedRequirements: [],
            assumptions: ['Registration arrives as an app event'],
            nodeSuggestions: [{ nodeId: 'email_1', message: 'Use your SMTP integration' }],
          },
        });
      }
      if (String(url).includes('/ai/workflows/approve')) {
        return axiosResponse(
          {
            success: true,
            data: { id: TEST_WORKFLOW_ID, name: 'Customer onboarding', status: 'DRAFT', latestVersion: 1 },
          },
          201,
        );
      }
      throw new Error(`Unexpected POST ${String(url)}`);
    });
    return { getSpy, postSpy };
  }

  it('shows a not-configured notice when the AI provider is disabled', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue(
      axiosResponse({ success: true, data: { configured: false } }),
    );

    renderAppAt('/ai-builder');

    expect(await screen.findByText(/AI provider is not configured/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Generate workflow draft' })).toBeDisabled();
  });

  it('generates a preview with validation and missing credentials, then requires explicit approval to save', async () => {
    const { postSpy } = mockAiEndpoints();

    renderAppAt('/ai-builder');
    expect(await screen.findByRole('heading', { name: 'AI workflow builder' })).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Describe your workflow'), {
      target: { value: 'Whenever a customer registers, send a welcome email' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate workflow draft' }));

    expect(await screen.findByText('Generated draft — not saved yet')).toBeInTheDocument();
    expect(screen.getByText('Welcome email')).toBeInTheDocument();
    expect(screen.getByText(/Missing credentials/)).toBeInTheDocument();
    expect(screen.getByText(/'integrationId' is required/)).toBeInTheDocument();
    expect(screen.getByText(/Use your SMTP integration/)).toBeInTheDocument();
    expect(postSpy).toHaveBeenCalledWith(
      '/ai/workflows/generate',
      expect.objectContaining({ prompt: expect.stringContaining('Whenever a customer registers') }),
    );

    // Approval is a two-step explicit action and is not triggered by generation.
    fireEvent.click(screen.getByRole('button', { name: 'Approve and save as draft…' }));
    expect(screen.getByRole('button', { name: 'Confirm — save draft' })).toBeInTheDocument();
    expect(screen.getByText(/as a new inactive/)).toBeInTheDocument();
    expect(postSpy).not.toHaveBeenCalledWith('/ai/workflows/approve', expect.anything());

    fireEvent.click(screen.getByRole('button', { name: 'Confirm — save draft' }));

    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith('/ai/workflows/approve', {
        name: 'Customer onboarding',
        description: 'Welcome flow',
        definition: expect.objectContaining({ schemaVersion: 1 }),
      });
    });
  });
});
