import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { axiosResponse, TEST_EXECUTION_ID, TEST_WORKFLOW_ID } from '../../../test/testUtils';
import { SIMPLE_WORKFLOW_DEFINITION } from '../../../test/workflowFixtures';
import {
  approveGeneratedWorkflow,
  explainExecution,
  generateWorkflow,
  getAiStatus,
  normalizeAiDefinition,
} from './aiApi';

describe('normalizeAiDefinition', () => {
  it('drops unsupported nodes and dangling edges and fills missing config defaults', () => {
    const { definition, droppedNodes } = normalizeAiDefinition({
      schemaVersion: 1,
      nodes: [
        {
          id: 'trigger_1',
          type: 'TRIGGER_MANUAL',
          position: { x: 0, y: 0 },
          data: { label: 'Manual', config: {} },
        },
        {
          id: 'teleport_1',
          type: 'ACTION_TELEPORT',
          position: { x: 0, y: 0 },
          data: { label: 'Teleport', config: {} },
        },
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          // No position and no config: defaults should fill in.
          data: { label: 'Log it' },
        },
      ],
      edges: [
        { id: 'e1', source: 'trigger_1', target: 'log_1' },
        { id: 'e2', source: 'teleport_1', target: 'log_1' },
      ],
    });

    expect(droppedNodes).toEqual(['ACTION_TELEPORT (teleport_1)']);
    expect(definition.nodes.map((node) => node.id)).toEqual(['trigger_1', 'log_1']);
    expect(definition.edges).toEqual([{ id: 'e1', source: 'trigger_1', target: 'log_1' }]);
    const logNode = definition.nodes[1];
    expect(logNode?.type).toBe('ACTION_LOG');
    if (logNode?.type === 'ACTION_LOG') {
      expect(logNode.data.config.message).toBe('');
    }
  });
});

describe('aiApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('reads AI status', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: { configured: true, model: 'test-model' } }),
    );

    await expect(getAiStatus()).resolves.toEqual({ configured: true, model: 'test-model' });
  });

  it('generates a draft and normalizes its definition', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          name: 'Onboarding',
          description: 'Welcome flow',
          definition: SIMPLE_WORKFLOW_DEFINITION,
          validation: { valid: true, errors: [] },
          missingCredentials: [],
          unsupportedRequirements: [],
          assumptions: [],
          nodeSuggestions: [],
        },
      }),
    );

    const generated = await generateWorkflow('Send a welcome email when a user registers');

    expect(postSpy).toHaveBeenCalledWith('/ai/workflows/generate', {
      prompt: 'Send a welcome email when a user registers',
    });
    expect(generated.definition.nodes).toHaveLength(2);
    expect(generated.validation?.valid).toBe(true);
  });

  it('approves a draft through the explicit approve endpoint', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        {
          success: true,
          data: { id: TEST_WORKFLOW_ID, name: 'Onboarding', status: 'DRAFT', latestVersion: 1 },
        },
        201,
      ),
    );

    const created = await approveGeneratedWorkflow({
      name: 'Onboarding',
      definition: SIMPLE_WORKFLOW_DEFINITION,
    });

    expect(postSpy).toHaveBeenCalledWith('/ai/workflows/approve', {
      name: 'Onboarding',
      definition: SIMPLE_WORKFLOW_DEFINITION,
    });
    expect(created).toMatchObject({ id: TEST_WORKFLOW_ID, status: 'DRAFT' });
  });

  it('explains a failed execution', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          executionId: TEST_EXECUTION_ID,
          status: 'FAILED',
          failedNodeId: 'email_1',
          summary: 'SMTP was unreachable',
          confirmedCauses: ['SMTP_UNAVAILABLE after 3 attempts'],
          possibleCauses: [],
          suggestedActions: ['Fix the SMTP host'],
          retryAdvice: 'Retry after fixing connectivity',
        },
      }),
    );

    const explanation = await explainExecution(TEST_EXECUTION_ID);

    expect(postSpy).toHaveBeenCalledWith(`/ai/executions/${TEST_EXECUTION_ID}/explain`);
    expect(explanation.summary).toBe('SMTP was unreachable');
    expect(explanation.confirmedCauses).toEqual(['SMTP_UNAVAILABLE after 3 attempts']);
  });
});
