import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { useEditorStore } from '../../../stores/editorStore';
import type { WorkflowDefinition } from '../../../types/workflow';
import {
  apiError,
  authenticate,
  axiosResponse,
  currentPath,
  renderAppAt,
  resetAuthState,
  TEST_WORKFLOW_ID,
  workflowDetailEnvelope,
  workflowListEnvelope,
  workflowStatusEnvelope,
  workflowSummary,
} from '../../../test/testUtils';
import { SIMPLE_WORKFLOW_DEFINITION } from '../../../test/workflowFixtures';
import type { WorkflowDetail } from '../../workflows/api/workflowApi';
import { createEditorNodeData } from '../constants/nodeConfigDefaults';
import type { WorkflowNodeType } from '../constants/nodePalette';
import { createDefaultWorkflowSettings } from '../constants/workflowDefaults';
import { parseWorkflowDefinition } from '../serialization/workflowDefinitionSchema';
import { serializeWorkflowDefinition } from '../serialization/workflowSerializer';

const EDITOR_PATH = `/workflows/${TEST_WORKFLOW_ID}/editor`;

const EMPTY_WORKFLOW_DEFINITION: WorkflowDefinition = {
  schemaVersion: 1,
  settings: createDefaultWorkflowSettings(),
  nodes: [],
  edges: [],
};

const SINGLE_LOG_DEFINITION: WorkflowDefinition = {
  schemaVersion: 1,
  settings: createDefaultWorkflowSettings(),
  nodes: [
    {
      id: 'action_log_1',
      type: 'ACTION_LOG',
      position: { x: 120, y: 80 },
      data: {
        label: 'Log',
        config: { message: '', level: 'INFO' },
      },
    },
  ],
  edges: [],
};

function mockWorkflowLoad(overrides: Partial<WorkflowDetail> = {}) {
  return vi
    .spyOn(apiClient, 'get')
    .mockResolvedValueOnce(axiosResponse(workflowDetailEnvelope(overrides)));
}

async function waitForLoaded(name = 'Customer onboarding') {
  await screen.findByRole('heading', { name }, { timeout: 5_000 });
  await waitFor(() => {
    expect(screen.queryByText('Loading workflow...')).not.toBeInTheDocument();
  });
}

function createDataTransfer(): DataTransfer {
  const values = new Map<string, string>();
  const dataTransfer = {
    dropEffect: 'none',
    effectAllowed: 'all',
    setData(format: string, value: string) {
      values.set(format, value);
    },
    getData(format: string) {
      return values.get(format) ?? '';
    },
  };
  return dataTransfer as unknown as DataTransfer;
}

function dragPaletteItemToCanvas(testId: string, x: number, y: number) {
  const dataTransfer = createDataTransfer();
  fireEvent.dragStart(screen.getByTestId(testId), { dataTransfer });
  const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
  fireEvent.dragOver(canvas, { dataTransfer, clientX: x, clientY: y });
  fireEvent.drop(canvas, { dataTransfer, clientX: x, clientY: y });
}

function getRenderedNode(canvas: HTMLElement, label: string): HTMLElement {
  const node = within(canvas).getByText(label).closest<HTMLElement>('[data-node-type]');
  if (node === null) {
    throw new Error(`Expected a rendered canvas node with label "${label}".`);
  }
  return node;
}

function deferredResponse() {
  let resolve!: (response: Awaited<ReturnType<typeof axiosResponse>>) => void;
  const promise = new Promise<Awaited<ReturnType<typeof axiosResponse>>>((resolvePromise) => {
    resolve = resolvePromise;
  });
  return { promise, resolve };
}

function extractSavedDefinition(payload: unknown): WorkflowDefinition {
  if (
    typeof payload !== 'object' ||
    payload === null ||
    !('definition' in payload)
  ) {
    throw new Error('Expected the update request to include a workflow definition.');
  }
  return parseWorkflowDefinition(payload.definition);
}

describe('WorkflowEditorPage', () => {
  beforeEach(() => {
    resetAuthState();
    useEditorStore.getState().resetGraph();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
    useEditorStore.getState().resetGraph();
  });

  it('redirects unauthenticated visitors to login without rendering the editor', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValue(
      axiosResponse({ success: true, data: { enabled: false, supabaseUrl: null } }),
    );

    renderAppAt(EDITOR_PATH);

    expect(
      await screen.findByRole('heading', { name: 'Sign in to Trigrid' }),
    ).toBeInTheDocument();
    expect(currentPath()).toBe('/login');
    expect(getSpy.mock.calls.every(([url]) => String(url).includes('/auth/google/config'))).toBe(true);
    expect(screen.queryByRole('application', { name: 'Workflow canvas' })).not.toBeInTheDocument();
  });

  it('renders the editor shell, palette, canvas controls, and workflow actions', async () => {
    authenticate();
    const getSpy = mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    expect(getSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}`);
    expect(screen.getByRole('link', { name: 'Back to workflows' })).toHaveAttribute(
      'href',
      '/workflows',
    );

    const palette = screen.getByRole('complementary', { name: 'Node palette' });
    expect(
      within(palette).getByText('Drag a block onto the canvas to add it.'),
    ).toBeInTheDocument();

    const triggers = within(palette).getByRole('region', { name: 'Triggers' });
    expect(within(triggers).getByText('Webhook trigger')).toBeInTheDocument();
    expect(within(triggers).getByText('Manual trigger')).toBeInTheDocument();
    expect(within(triggers).getByText('Schedule trigger')).toBeInTheDocument();
    expect(within(triggers).getByText('App event trigger')).toBeInTheDocument();

    const conditions = within(palette).getByRole('region', { name: 'Conditions' });
    expect(within(conditions).getByText('Condition')).toBeInTheDocument();

    const actions = within(palette).getByRole('region', { name: 'Actions' });
    for (const label of [
      'Send email',
      'HTTP request',
      'Database',
      'Notification',
      'Delay',
      'Log',
    ]) {
      expect(within(actions).getByText(label)).toBeInTheDocument();
    }

    expect(screen.getByText('Select a node to configure it.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    const header = screen.getByRole('banner');
    expect(within(header).getByText('Active')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: 'Deactivate' })).toBeEnabled();
    expect(within(header).queryByRole('button', { name: 'Activate' })).not.toBeInTheDocument();
    expect(within(header).queryByText('Unsaved changes')).not.toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Main navigation' })).not.toBeInTheDocument();

    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    expect(within(canvas).getByTestId('rf__controls')).toBeInTheDocument();
    expect(within(canvas).getByTestId('rf__minimap')).toBeInTheDocument();
    expect(canvas.querySelector('.react-flow__background')).not.toBeNull();
    expect(screen.getByText('Empty canvas')).toBeInTheDocument();
    expect(
      screen.getByText('Drag a block from the palette to add your first node.'),
    ).toBeInTheDocument();
  });

  it('loads a workflow definition into the canvas graph and settings', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    expect(await within(canvas).findByText('Manual trigger')).toBeInTheDocument();
    expect(await within(canvas).findByText('Log')).toBeInTheDocument();
    expect(screen.queryByText('Empty canvas')).not.toBeInTheDocument();

    const state = useEditorStore.getState();
    expect(state.nodes.map((node) => node.id)).toEqual(['trigger_manual_1', 'action_log_1']);
    expect(state.nodes[0]?.position).toEqual({ x: 40, y: 80 });
    expect(state.nodes[1]?.data).toEqual({
      label: 'Log',
      nodeType: 'ACTION_LOG',
      config: { message: 'Workflow started', level: 'INFO' },
    });
    expect(state.edges).toEqual([
      { id: 'edge_1', source: 'trigger_manual_1', target: 'action_log_1' },
    ]);
    expect(state.settings).toEqual(SIMPLE_WORKFLOW_DEFINITION.settings);
    expect(state.isDirty).toBe(false);
    expect(state.selectedNodeId).toBeNull();
  });

  it('adds trigger, condition, and action nodes by dragging palette items onto the canvas', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    expect(screen.getByText('Empty canvas')).toBeInTheDocument();

    dragPaletteItemToCanvas('palette-item-TRIGGER_WEBHOOK', 240, 160);
    expect(await within(canvas).findByText('Webhook trigger')).toBeInTheDocument();
    expect(screen.queryByText('Empty canvas')).not.toBeInTheDocument();

    dragPaletteItemToCanvas('palette-item-CONDITION', 480, 160);
    dragPaletteItemToCanvas('palette-item-ACTION_SEND_EMAIL', 720, 160);

    expect(await within(canvas).findByText('Condition')).toBeInTheDocument();
    expect(await within(canvas).findByText('Send email')).toBeInTheDocument();

    const renderedNodes = canvas.querySelectorAll('.react-flow__node');
    expect(renderedNodes).toHaveLength(3);
    const nodeIds = Array.from(renderedNodes).map((node) => node.getAttribute('data-id'));
    expect(new Set(nodeIds).size).toBe(3);

    const storeState = useEditorStore.getState();
    expect(storeState.nodes.map((node) => node.id)).toEqual([
      'trigger_webhook_1',
      'condition_1',
      'action_send_email_1',
    ]);
    expect(storeState.nodes.map((node) => node.data.nodeType)).toEqual([
      'TRIGGER_WEBHOOK',
      'CONDITION',
      'ACTION_SEND_EMAIL',
    ]);
    expect(storeState.isDirty).toBe(true);

    const triggerNode = getRenderedNode(canvas, 'Webhook trigger');
    expect(within(triggerNode).getByText('Trigger')).toBeInTheDocument();
    expect(triggerNode.querySelector('svg')).not.toBeNull();
    expect(triggerNode.querySelectorAll('.react-flow__handle')).toHaveLength(1);
    expect(triggerNode.querySelector('.react-flow__handle.source')).toHaveAttribute(
      'data-handlepos',
      'right',
    );
    expect(triggerNode.querySelector('.react-flow__handle.target')).toBeNull();

    const conditionNode = getRenderedNode(canvas, 'Condition');
    expect(within(conditionNode).getByText('Branch')).toBeInTheDocument();
    expect(conditionNode.querySelectorAll('.react-flow__handle')).toHaveLength(3);
    expect(conditionNode.querySelectorAll('.react-flow__handle.source')).toHaveLength(2);
    expect(conditionNode.querySelector('.react-flow__handle.target')).not.toBeNull();

    const actionNode = getRenderedNode(canvas, 'Send email');
    expect(within(actionNode).getByText('Action')).toBeInTheDocument();
    expect(actionNode.querySelectorAll('.react-flow__handle')).toHaveLength(2);
    expect(actionNode.querySelector('.react-flow__handle.target')).toHaveAttribute(
      'data-handlepos',
      'left',
    );
    expect(actionNode.querySelector('.react-flow__handle.source')).toHaveAttribute(
      'data-handlepos',
      'right',
    );
  });

  it('renders labeled true and false source handles on condition nodes', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    dragPaletteItemToCanvas('palette-item-CONDITION', 320, 180);

    expect(await within(canvas).findByText('Condition')).toBeInTheDocument();
    const conditionNode = getRenderedNode(canvas, 'Condition');

    const targetHandle = conditionNode.querySelector('.react-flow__handle.target');
    const trueHandle = conditionNode.querySelector(
      '.react-flow__handle.source[data-handleid="true"]',
    );
    const falseHandle = conditionNode.querySelector(
      '.react-flow__handle.source[data-handleid="false"]',
    );

    expect(targetHandle).toHaveAttribute('data-handlepos', 'left');
    expect(trueHandle).not.toBeNull();
    expect(falseHandle).not.toBeNull();
    expect(trueHandle).toHaveAttribute('data-handlepos', 'right');
    expect(falseHandle).toHaveAttribute('data-handlepos', 'right');
    expect(conditionNode.querySelectorAll('.react-flow__handle.source')).toHaveLength(2);
    expect(conditionNode.querySelectorAll('.react-flow__handle')).toHaveLength(3);
    expect(within(conditionNode).getByText('true')).toBeInTheDocument();
    expect(within(conditionNode).getByText('false')).toBeInTheDocument();
  });

  it('allows only one trigger and disables trigger palette items once one is added', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const palette = screen.getByRole('complementary', { name: 'Node palette' });
    const triggers = within(palette).getByRole('region', { name: 'Triggers' });
    const triggerItems = within(triggers).getAllByTestId(/^palette-item-TRIGGER_/);
    expect(triggerItems).toHaveLength(4);
    for (const item of triggerItems) {
      expect(item).not.toHaveAttribute('aria-disabled');
      expect(item).toHaveAttribute('draggable', 'true');
    }

    dragPaletteItemToCanvas('palette-item-TRIGGER_WEBHOOK', 240, 160);
    expect(await within(canvas).findByText('Webhook trigger')).toBeInTheDocument();

    for (const item of within(triggers).getAllByTestId(/^palette-item-TRIGGER_/)) {
      expect(item).toHaveAttribute('aria-disabled', 'true');
      expect(item).toHaveAttribute('draggable', 'false');
      expect(item).toHaveAttribute('title', 'Only one trigger is allowed per workflow');
    }
    expect(
      within(triggers).getByText(
        'Only one trigger per workflow. Remove the current trigger to add another.',
      ),
    ).toBeInTheDocument();

    act(() => {
      useEditorStore.getState().markClean();
    });
    dragPaletteItemToCanvas('palette-item-TRIGGER_MANUAL', 480, 160);
    expect(canvas.querySelectorAll('.react-flow__node')).toHaveLength(1);
    expect(useEditorStore.getState().nodes.map((node) => node.data.nodeType)).toEqual([
      'TRIGGER_WEBHOOK',
    ]);
    expect(useEditorStore.getState().isDirty).toBe(false);

    act(() => {
      useEditorStore.getState().onNodesChange([{ id: 'trigger_webhook_1', type: 'remove' }]);
    });
    await waitFor(() => {
      expect(canvas.querySelectorAll('.react-flow__node')).toHaveLength(0);
    });
    for (const item of within(triggers).getAllByTestId(/^palette-item-TRIGGER_/)) {
      expect(item).not.toHaveAttribute('aria-disabled');
      expect(item).toHaveAttribute('draggable', 'true');
    }
    expect(
      within(triggers).queryByText(
        'Only one trigger per workflow. Remove the current trigger to add another.',
      ),
    ).not.toBeInTheDocument();

    dragPaletteItemToCanvas('palette-item-TRIGGER_MANUAL', 480, 160);
    expect(await within(canvas).findByText('Manual trigger')).toBeInTheDocument();
    expect(useEditorStore.getState().nodes.map((node) => node.data.nodeType)).toEqual([
      'TRIGGER_MANUAL',
    ]);
  });

  it('renders custom node cards with icons and handles for every palette node type', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const nodeCases: Array<{
      type: WorkflowNodeType;
      label: string;
      category: string;
      handleCount: number;
    }> = [
      {
        type: 'TRIGGER_WEBHOOK',
        label: 'Webhook trigger',
        category: 'Trigger',
        handleCount: 1,
      },
      {
        type: 'TRIGGER_MANUAL',
        label: 'Manual trigger',
        category: 'Trigger',
        handleCount: 1,
      },
      {
        type: 'TRIGGER_SCHEDULE',
        label: 'Schedule trigger',
        category: 'Trigger',
        handleCount: 1,
      },
      {
        type: 'TRIGGER_APP_EVENT',
        label: 'App event trigger',
        category: 'Trigger',
        handleCount: 1,
      },
      {
        type: 'CONDITION',
        label: 'Condition',
        category: 'Branch',
        handleCount: 3,
      },
      {
        type: 'ACTION_SEND_EMAIL',
        label: 'Send email',
        category: 'Action',
        handleCount: 2,
      },
      {
        type: 'ACTION_HTTP_REQUEST',
        label: 'HTTP request',
        category: 'Action',
        handleCount: 2,
      },
      {
        type: 'ACTION_DATABASE',
        label: 'Database',
        category: 'Action',
        handleCount: 2,
      },
      {
        type: 'ACTION_NOTIFICATION',
        label: 'Notification',
        category: 'Action',
        handleCount: 2,
      },
      {
        type: 'ACTION_DELAY',
        label: 'Delay',
        category: 'Action',
        handleCount: 2,
      },
      {
        type: 'ACTION_LOG',
        label: 'Log',
        category: 'Action',
        handleCount: 2,
      },
    ];

    act(() => {
      useEditorStore.getState().setGraph(
        nodeCases.map((nodeCase, index) => ({
          id: `${nodeCase.type.toLowerCase()}_${index}`,
          type: nodeCase.type,
          position: {
            x: 80 + (index % 4) * 240,
            y: 120 + Math.floor(index / 4) * 160,
          },
          data: createEditorNodeData(nodeCase.type, nodeCase.label),
        })),
        [],
      );
    });

    await waitFor(() => {
      expect(canvas.querySelectorAll('.react-flow__node')).toHaveLength(nodeCases.length);
    });

    for (const nodeCase of nodeCases) {
      const node = getRenderedNode(canvas, nodeCase.label);
      expect(within(node).getByText(nodeCase.category)).toBeInTheDocument();
      expect(node.querySelector('svg')).not.toBeNull();
      expect(node.querySelector('.react-flow__handle.source')).not.toBeNull();
      expect(node.querySelectorAll('.react-flow__handle')).toHaveLength(nodeCase.handleCount);

      if (nodeCase.handleCount === 1) {
        expect(node.querySelector('.react-flow__handle.target')).toBeNull();
      } else {
        expect(node.querySelector('.react-flow__handle.target')).not.toBeNull();
      }

      if (nodeCase.category === 'Branch') {
        expect(node.querySelectorAll('.react-flow__handle.source')).toHaveLength(2);
      } else {
        expect(node.querySelectorAll('.react-flow__handle.source')).toHaveLength(1);
      }
    }
  });

  it('ignores dropped payloads that are not recognized palette node types', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const dataTransfer = createDataTransfer();
    dataTransfer.setData('application/reactflow', 'UNKNOWN_NODE');

    fireEvent.dragOver(canvas, { dataTransfer, clientX: 200, clientY: 200 });
    fireEvent.drop(canvas, { dataTransfer, clientX: 200, clientY: 200 });

    expect(screen.getByText('Empty canvas')).toBeInTheDocument();
    expect(canvas.querySelectorAll('.react-flow__node')).toHaveLength(0);
  });

  it('syncs selection and removal with the loaded editor store graph', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SINGLE_LOG_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    expect(await within(canvas).findByText('Log')).toBeInTheDocument();
    expect(screen.queryByText('Empty canvas')).not.toBeInTheDocument();

    const card = within(canvas).getByText('Log').closest<HTMLElement>('[data-node-type]');
    expect(card).not.toBeNull();
    expect(card).not.toHaveClass('ring-2');

    act(() => {
      useEditorStore.getState().selectNode('action_log_1');
    });

    await waitFor(() => {
      expect(card).toHaveClass('ring-2');
    });
    expect(useEditorStore.getState().selectedNodeId).toBe('action_log_1');
    expect(useEditorStore.getState().isDirty).toBe(false);

    act(() => {
      useEditorStore.getState().onNodesChange([{ id: 'action_log_1', type: 'remove' }]);
    });

    await waitFor(() => {
      expect(canvas.querySelectorAll('.react-flow__node')).toHaveLength(0);
    });
    expect(screen.getByText('Empty canvas')).toBeInTheDocument();
    expect(useEditorStore.getState().isDirty).toBe(true);
  });

  it('opens the configuration panel for the selected node and updates graph state from its form', async () => {
    authenticate();
    mockWorkflowLoad({ definition: EMPTY_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);

    await waitForLoaded();
    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    dragPaletteItemToCanvas('palette-item-ACTION_LOG', 300, 200);
    expect(await within(canvas).findByText('Log')).toBeInTheDocument();

    const panel = screen.getByRole('complementary', { name: 'Node configuration' });
    expect(within(panel).getByText('Select a node to configure it.')).toBeInTheDocument();

    act(() => {
      useEditorStore.getState().selectNode('action_log_1');
    });

    const labelInput = await within(panel).findByLabelText('Label');
    expect(labelInput).toHaveValue('Log');
    expect(within(panel).getByText('Log settings')).toBeInTheDocument();

    fireEvent.change(labelInput, { target: { value: 'Audit log' } });
    expect(await within(canvas).findByText('Audit log')).toBeInTheDocument();
    expect(within(panel).getByText('Log settings')).toBeInTheDocument();

    fireEvent.change(within(panel).getByLabelText('Message'), {
      target: { value: 'Processed {{trigger.body.email}}' },
    });
    fireEvent.change(within(panel).getByLabelText('Level'), {
      target: { value: 'WARN' },
    });

    expect(useEditorStore.getState().nodes[0]?.data).toEqual({
      label: 'Audit log',
      nodeType: 'ACTION_LOG',
      config: { message: 'Processed {{trigger.body.email}}', level: 'WARN' },
    });
    expect(useEditorStore.getState().isDirty).toBe(true);

    act(() => {
      useEditorStore.getState().selectNode(null);
    });
    expect(within(panel).getByText('Select a node to configure it.')).toBeInTheDocument();
  });

  it('saves the serialized graph with PUT and advances the base version', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          status: 'ACTIVE',
          latestVersion: 3,
        }),
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Audit log');
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Workflow saved as version 3.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledTimes(1);
    expect(putSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}`, {
      name: 'Customer onboarding',
      description: 'Welcome new customers',
      baseVersion: 2,
      definition: {
        schemaVersion: 1,
        settings: SIMPLE_WORKFLOW_DEFINITION.settings,
        nodes: [
          {
            id: 'trigger_manual_1',
            type: 'TRIGGER_MANUAL',
            position: { x: 40, y: 80 },
            data: { label: 'Manual trigger', config: {} },
          },
          {
            id: 'action_log_1',
            type: 'ACTION_LOG',
            position: { x: 320, y: 80 },
            data: {
              label: 'Audit log',
              config: { message: 'Workflow started', level: 'INFO' },
            },
          },
        ],
        edges: [{ id: 'edge_1', source: 'trigger_manual_1', target: 'action_log_1' }],
      },
    });
    expect(useEditorStore.getState().isDirty).toBe(false);
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();

    putSpy.mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          status: 'ACTIVE',
          latestVersion: 4,
        }),
        timestamp: '2026-12-19T10:06:00Z',
      }),
    );
    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Audit log v2');
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Workflow saved as version 4.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledTimes(2);
    expect(putSpy).toHaveBeenLastCalledWith(
      `/workflows/${TEST_WORKFLOW_ID}`,
      expect.objectContaining({ baseVersion: 3 }),
    );
  });

  it('shows save-time backend validation errors on nodes and general errors in the banner', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    const putSpy = vi.spyOn(apiClient, 'put').mockRejectedValueOnce(
      apiError(400, {
        code: 'VALIDATION_FAILED',
        message: 'Request validation failed.',
        details: [
          {
            field: 'definition',
            message: "node 'action_log_1': MISSING_FIELD - 'message' is required",
          },
          {
            field: 'definition',
            message: "node 'action_log_1': INVALID_CONFIG - must be a valid expression",
          },
          { field: 'definition', message: "'edges' must be an array" },
          { field: 'name', message: 'must not be blank' },
        ],
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText('Please check the highlighted fields and try again.'),
    ).toBeInTheDocument();
    expect(screen.getByText("'edges' must be an array")).toBeInTheDocument();
    expect(screen.getByText('Name: Must not be blank')).toBeInTheDocument();

    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const logCard = getRenderedNode(canvas, 'Log');
    await waitFor(() => {
      expect(logCard).toHaveAttribute('data-has-errors', 'true');
    });
    expect(logCard).toHaveClass('border-rose-500/80');
    expect(within(logCard).getByText("'message' is required")).toBeInTheDocument();
    expect(within(logCard).getByText('must be a valid expression')).toBeInTheDocument();
    expect(getRenderedNode(canvas, 'Manual trigger')).not.toHaveAttribute('data-has-errors');
    expect(useEditorStore.getState().nodeErrors).toEqual({
      action_log_1: [
        { code: 'MISSING_FIELD', message: "'message' is required" },
        { code: 'INVALID_CONFIG', message: 'must be a valid expression' },
      ],
    });

    putSpy.mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({ latestVersion: 3 }),
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Workflow saved as version 3.')).toBeInTheDocument();
    await waitFor(() => {
      expect(logCard).not.toHaveAttribute('data-has-errors');
    });
    expect(within(logCard).queryByText("'message' is required")).not.toBeInTheDocument();
    expect(screen.queryByText("'edges' must be an array")).not.toBeInTheDocument();
    expect(useEditorStore.getState().nodeErrors).toEqual({});
  });

  it('maps structured WORKFLOW_INVALID errors onto nodes and reports unmatched nodes in the banner', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    vi.spyOn(apiClient, 'put').mockRejectedValueOnce(
      apiError(422, {
        code: 'WORKFLOW_INVALID',
        message: 'Workflow definition failed validation.',
        details: [
          {
            nodeId: 'action_log_1',
            code: 'UNREACHABLE_NODE',
            message: 'Node is not connected to the trigger',
          },
          {
            nodeId: 'ghost_1',
            code: 'INVALID_CONFIG',
            message: 'Unknown node error',
          },
          {
            nodeId: null,
            code: 'NO_TRIGGER',
            message: 'Workflow definition must contain exactly one trigger node',
          },
        ],
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText('The workflow definition is invalid. Check its nodes and connections.'),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Workflow definition must contain exactly one trigger node'),
    ).toBeInTheDocument();
    expect(screen.getByText('Node "ghost_1": Unknown node error')).toBeInTheDocument();

    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const logCard = getRenderedNode(canvas, 'Log');
    await waitFor(() => {
      expect(logCard).toHaveAttribute('data-has-errors', 'true');
    });
    expect(within(logCard).getByText('Node is not connected to the trigger')).toBeInTheDocument();
    expect(useEditorStore.getState().nodeErrors).toEqual({
      action_log_1: [
        { code: 'UNREACHABLE_NODE', message: 'Node is not connected to the trigger' },
      ],
    });
  });

  it('shows save conflicts and keeps the editor dirty', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    vi.spyOn(apiClient, 'put').mockRejectedValueOnce(
      apiError(409, { code: 'VERSION_CONFLICT', message: 'Workflow version conflict.' }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Changed log');
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText('This workflow changed while you were editing. Reload and try again.'),
    ).toBeInTheDocument();
    expect(useEditorStore.getState().isDirty).toBe(true);
    expect(useEditorStore.getState().nodeErrors).toEqual({});
  });

  it('shows a load error with retry and disables saving until the workflow loads', async () => {
    authenticate();
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockRejectedValueOnce(
        apiError(404, { code: 'WORKFLOW_NOT_FOUND', message: 'Workflow not found.' }),
      )
      .mockResolvedValueOnce(
        axiosResponse(
          workflowDetailEnvelope({
            name: 'Recovered workflow',
            definition: EMPTY_WORKFLOW_DEFINITION,
          }),
        ),
      );

    renderAppAt(EDITOR_PATH);

    expect(
      await screen.findByText('This workflow could not be found. It may have been deleted.'),
    ).toBeInTheDocument();
    expect(screen.queryByText('Loading workflow...')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Activate' })).toBeDisabled();

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitForLoaded('Recovered workflow');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    expect(getSpy).toHaveBeenCalledTimes(2);
    expect(getSpy).toHaveBeenNthCalledWith(1, `/workflows/${TEST_WORKFLOW_ID}`);
    expect(getSpy).toHaveBeenNthCalledWith(2, `/workflows/${TEST_WORKFLOW_ID}`);
  });

  it('opens from the workflows list and shows the loaded workflow name', async () => {
    authenticate();
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce(axiosResponse(workflowListEnvelope([workflowSummary()])))
      .mockResolvedValueOnce(
        axiosResponse(
          workflowDetailEnvelope({
            name: 'Customer onboarding',
            definition: EMPTY_WORKFLOW_DEFINITION,
          }),
        ),
      );

    renderAppAt('/workflows');

    const workflowLink = await screen.findByRole('link', { name: 'Customer onboarding' });
    expect(workflowLink).toHaveAttribute('href', EDITOR_PATH);

    fireEvent.click(workflowLink);

    await waitForLoaded('Customer onboarding');
    expect(currentPath()).toBe(EDITOR_PATH);
    expect(screen.queryByRole('navigation', { name: 'Main navigation' })).not.toBeInTheDocument();
    expect(getSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}`);
  });

  it('activates an inactive workflow with a pending state and updates the header controls', async () => {
    authenticate();
    mockWorkflowLoad({
      status: 'INACTIVE',
      latestVersion: 2,
      activeVersion: undefined,
      definition: SIMPLE_WORKFLOW_DEFINITION,
    });
    const pending = deferredResponse();
    const postSpy = vi.spyOn(apiClient, 'post').mockReturnValueOnce(pending.promise);

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    expect(within(screen.getByRole('banner')).getByText('Inactive')).toBeInTheDocument();
    expect(within(screen.getByRole('banner')).getByRole('button', { name: 'Activate' })).toBeEnabled();

    fireEvent.click(screen.getByRole('button', { name: 'Activate' }));

    const activatingButton = await screen.findByRole('button', { name: 'Activating...' });
    expect(activatingButton).toBeDisabled();
    expect(activatingButton).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();

    await act(async () => {
      pending.resolve(
        axiosResponse(workflowStatusEnvelope({ status: 'ACTIVE', activeVersion: 2 })),
      );
      await pending.promise;
    });

    expect(await screen.findByText('Workflow activated as version 2.')).toBeInTheDocument();
    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/activate`, {});
    const header = screen.getByRole('banner');
    expect(within(header).getByText('Active')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: 'Deactivate' })).toBeEnabled();
    expect(within(header).queryByRole('button', { name: 'Activate' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
  });

  it('activates a workflow when the response omits activeVersion', async () => {
    authenticate();
    mockWorkflowLoad({
      status: 'INACTIVE',
      definition: EMPTY_WORKFLOW_DEFINITION,
    });
    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: { id: TEST_WORKFLOW_ID, status: 'ACTIVE' },
        timestamp: '2026-12-19T10:00:00Z',
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Activate' }));

    expect(await screen.findByText('Workflow activated.')).toBeInTheDocument();
    expect(within(screen.getByRole('banner')).getByText('Active')).toBeInTheDocument();
  });

  it('maps activation validation errors onto nodes and clears them on a successful retry', async () => {
    authenticate();
    mockWorkflowLoad({
      status: 'DRAFT',
      definition: SIMPLE_WORKFLOW_DEFINITION,
    });
    const postSpy = vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(422, {
        code: 'WORKFLOW_INVALID',
        message: 'Workflow definition failed validation.',
        details: [
          {
            nodeId: 'action_log_1',
            code: 'MISSING_FIELD',
            message: "'message' is required",
          },
          {
            nodeId: null,
            code: 'NO_TRIGGER',
            message: 'Workflow definition must contain exactly one trigger node',
          },
          {
            nodeId: 'ghost_1',
            code: 'INVALID_CONFIG',
            message: 'Unknown node error',
          },
        ],
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    fireEvent.click(screen.getByRole('button', { name: 'Activate' }));

    expect(
      await screen.findByText(
        'The workflow definition is invalid. Check its nodes and connections.',
      ),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Workflow definition must contain exactly one trigger node'),
    ).toBeInTheDocument();
    expect(screen.getByText('Node "ghost_1": Unknown node error')).toBeInTheDocument();

    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    const logCard = getRenderedNode(canvas, 'Log');
    await waitFor(() => {
      expect(logCard).toHaveAttribute('data-has-errors', 'true');
    });
    expect(within(logCard).getByText("'message' is required")).toBeInTheDocument();
    expect(useEditorStore.getState().nodeErrors).toEqual({
      action_log_1: [{ code: 'MISSING_FIELD', message: "'message' is required" }],
    });
    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/activate`, {});
    expect(within(screen.getByRole('banner')).getByText('Draft')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Activate' })).toBeEnabled();

    postSpy.mockResolvedValueOnce(
      axiosResponse(workflowStatusEnvelope({ status: 'ACTIVE', activeVersion: 2 })),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Activate' }));

    expect(await screen.findByText('Workflow activated as version 2.')).toBeInTheDocument();
    await waitFor(() => {
      expect(logCard).not.toHaveAttribute('data-has-errors');
    });
    expect(useEditorStore.getState().nodeErrors).toEqual({});
    expect(
      screen.queryByText('Workflow definition must contain exactly one trigger node'),
    ).not.toBeInTheDocument();
  });

  it('deactivates an active workflow with a pending state and preserves node errors', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    const pending = deferredResponse();
    const postSpy = vi.spyOn(apiClient, 'post').mockReturnValueOnce(pending.promise);

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    act(() => {
      useEditorStore.getState().setNodeErrors({
        action_log_1: [{ code: 'KEEP_ME', message: 'Existing node error' }],
      });
    });

    fireEvent.click(screen.getByRole('button', { name: 'Deactivate' }));

    const deactivatingButton = await screen.findByRole('button', { name: 'Deactivating...' });
    expect(deactivatingButton).toBeDisabled();
    expect(deactivatingButton).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();

    await act(async () => {
      pending.resolve(
        axiosResponse(workflowStatusEnvelope({ status: 'INACTIVE', activeVersion: 2 })),
      );
      await pending.promise;
    });

    expect(await screen.findByText('Workflow deactivated.')).toBeInTheDocument();
    expect(postSpy).toHaveBeenCalledWith(`/workflows/${TEST_WORKFLOW_ID}/deactivate`);
    const header = screen.getByRole('banner');
    expect(within(header).getByText('Inactive')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: 'Activate' })).toBeEnabled();
    expect(within(header).queryByRole('button', { name: 'Deactivate' })).not.toBeInTheDocument();
    expect(useEditorStore.getState().nodeErrors).toEqual({
      action_log_1: [{ code: 'KEEP_ME', message: 'Existing node error' }],
    });
  });

  it('keeps the workflow active and reports an error when deactivation fails', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(404, { code: 'WORKFLOW_NOT_FOUND', message: 'Workflow not found.' }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    act(() => {
      useEditorStore.getState().setNodeErrors({
        action_log_1: [{ code: 'KEEP_ME', message: 'Existing node error' }],
      });
    });
    fireEvent.click(screen.getByRole('button', { name: 'Deactivate' }));

    expect(
      await screen.findByText('This workflow could not be found. It may have been deleted.'),
    ).toBeInTheDocument();
    const header = screen.getByRole('banner');
    expect(within(header).getByText('Active')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: 'Deactivate' })).toBeEnabled();
    expect(screen.queryByText('Workflow deactivated.')).not.toBeInTheDocument();
    expect(useEditorStore.getState().nodeErrors).toEqual({
      action_log_1: [{ code: 'KEEP_ME', message: 'Existing node error' }],
    });
  });

  it('disables activation while there are unsaved changes and re-enables it after saving', async () => {
    authenticate();
    mockWorkflowLoad({
      status: 'DRAFT',
      latestVersion: 2,
      activeVersion: undefined,
      definition: SIMPLE_WORKFLOW_DEFINITION,
    });
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({ status: 'DRAFT', latestVersion: 3 }),
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    const header = screen.getByRole('banner');
    expect(within(header).getByText('Draft')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: 'Activate' })).toBeEnabled();
    expect(within(header).queryByText('Unsaved changes')).not.toBeInTheDocument();

    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Changed log');
    });

    expect(within(header).getByText('Unsaved changes')).toBeInTheDocument();
    const activateButton = within(header).getByRole('button', { name: 'Activate' });
    expect(activateButton).toBeDisabled();
    expect(activateButton).toHaveAttribute('title', 'Save your changes before activating');

    fireEvent.click(within(header).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Workflow saved as version 3.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledTimes(1);
    expect(within(header).queryByText('Unsaved changes')).not.toBeInTheDocument();
    const enabledActivate = within(header).getByRole('button', { name: 'Activate' });
    expect(enabledActivate).toBeEnabled();
    expect(enabledActivate).toHaveAttribute(
      'title',
      'Activate the latest saved version of this workflow',
    );
  });

  it('warns before unloading or leaving the editor when there are unsaved changes', async () => {
    authenticate();
    const getSpy = mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Changed log');
    });

    const dirtyUnload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(dirtyUnload);
    expect(dirtyUnload.defaultPrevented).toBe(true);

    fireEvent.click(screen.getByRole('link', { name: 'Back to workflows' }));

    expect(currentPath()).toBe(EDITOR_PATH);
    const dialog = screen.getByRole('dialog', { name: 'Discard unsaved changes?' });
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(
      within(dialog).getByText(
        'You have unsaved changes to this workflow. If you leave now, those changes will be lost.',
      ),
    ).toBeInTheDocument();

    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(useEditorStore.getState().isDirty).toBe(true);
    expect(useEditorStore.getState().nodes[1]?.data.label).toBe('Changed log');

    fireEvent.click(screen.getByRole('link', { name: 'Back to workflows' }));
    expect(screen.getByRole('dialog', { name: 'Discard unsaved changes?' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Stay' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(currentPath()).toBe(EDITOR_PATH);
    expect(useEditorStore.getState().isDirty).toBe(true);

    fireEvent.click(screen.getByRole('link', { name: 'Back to workflows' }));
    const backdropDialog = screen.getByRole('dialog', { name: 'Discard unsaved changes?' });
    const backdrop = backdropDialog.parentElement;
    expect(backdrop).not.toBeNull();
    if (backdrop !== null) {
      fireEvent.click(backdrop);
    }
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(currentPath()).toBe(EDITOR_PATH);
    expect(useEditorStore.getState().isDirty).toBe(true);
    expect(getSpy).toHaveBeenCalledTimes(1);
  });

  it('discards unsaved changes and navigates back to the workflows list', async () => {
    authenticate();
    const getSpy = mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    getSpy.mockResolvedValueOnce(axiosResponse(workflowListEnvelope([])));

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();
    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Changed log');
    });

    fireEvent.click(screen.getByRole('link', { name: 'Back to workflows' }));
    fireEvent.click(screen.getByRole('button', { name: 'Discard changes' }));

    await waitFor(() => {
      expect(currentPath()).toBe('/workflows');
    });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(useEditorStore.getState().isDirty).toBe(false);
    expect(useEditorStore.getState().nodes).toEqual([]);
    expect(getSpy).toHaveBeenCalledTimes(2);
  });

  it('navigates back without prompting when there are no unsaved changes', async () => {
    authenticate();
    const getSpy = mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    getSpy.mockResolvedValueOnce(axiosResponse(workflowListEnvelope([])));

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    const cleanUnload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(cleanUnload);
    expect(cleanUnload.defaultPrevented).toBe(false);

    fireEvent.click(screen.getByRole('link', { name: 'Back to workflows' }));

    await waitFor(() => {
      expect(currentPath()).toBe('/workflows');
    });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(getSpy).toHaveBeenCalledTimes(2);
  });

  it('builds an onboarding workflow, saves it, and reloads the same graph', async () => {
    authenticate();
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse(
        workflowDetailEnvelope({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          status: 'DRAFT',
          latestVersion: 1,
          activeVersion: undefined,
          definition: EMPTY_WORKFLOW_DEFINITION,
        }),
      ),
    );
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          status: 'DRAFT',
          latestVersion: 2,
        }),
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    const canvas = screen.getByRole('application', { name: 'Workflow canvas' });
    dragPaletteItemToCanvas('palette-item-TRIGGER_WEBHOOK', 200, 140);
    expect(await within(canvas).findByText('Webhook trigger')).toBeInTheDocument();
    dragPaletteItemToCanvas('palette-item-CONDITION', 420, 140);
    expect(await within(canvas).findByText('Condition')).toBeInTheDocument();
    dragPaletteItemToCanvas('palette-item-ACTION_SEND_EMAIL', 680, 80);
    dragPaletteItemToCanvas('palette-item-ACTION_LOG', 680, 240);
    expect(await within(canvas).findByText('Send email')).toBeInTheDocument();
    expect(await within(canvas).findByText('Log')).toBeInTheDocument();

    act(() => {
      useEditorStore.getState().onNodesChange([
        {
          id: 'trigger_webhook_1',
          type: 'position',
          position: { x: 80, y: 120 },
          dragging: false,
        },
        {
          id: 'condition_1',
          type: 'position',
          position: { x: 320, y: 120 },
          dragging: false,
        },
        {
          id: 'action_send_email_1',
          type: 'position',
          position: { x: 560, y: 40 },
          dragging: false,
        },
        {
          id: 'action_log_1',
          type: 'position',
          position: { x: 560, y: 200 },
          dragging: false,
        },
      ]);
    });

    const panel = screen.getByRole('complementary', { name: 'Node configuration' });

    act(() => {
      useEditorStore.getState().selectNode('trigger_webhook_1');
    });
    fireEvent.change(within(panel).getByLabelText('Label'), {
      target: { value: 'New customer webhook' },
    });
    fireEvent.click(within(panel).getByLabelText('Require signature'));

    act(() => {
      useEditorStore.getState().selectNode('condition_1');
    });
    fireEvent.change(within(panel).getByLabelText('Label'), {
      target: { value: 'Has email?' },
    });
    const conditionRule = within(panel).getByRole('group', { name: 'Rule 1' });
    fireEvent.change(within(conditionRule).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(within(conditionRule).getByLabelText('Operator'), {
      target: { value: 'IS_NOT_EMPTY' },
    });

    act(() => {
      useEditorStore.getState().selectNode('action_send_email_1');
    });
    fireEvent.change(within(panel).getByLabelText('Label'), {
      target: { value: 'Welcome email' },
    });
    fireEvent.change(within(panel).getByLabelText('Integration ID'), {
      target: { value: '33333333-3333-4333-8333-333333333333' },
    });
    fireEvent.change(within(panel).getByLabelText('To'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(within(panel).getByLabelText('Subject'), {
      target: { value: 'Welcome to Trigrid' },
    });
    fireEvent.change(within(panel).getByLabelText('Body'), {
      target: { value: 'Hi {{trigger.body.name}}, welcome!' },
    });

    act(() => {
      useEditorStore.getState().selectNode('action_log_1');
    });
    fireEvent.change(within(panel).getByLabelText('Label'), {
      target: { value: 'Missing email log' },
    });
    fireEvent.change(within(panel).getByLabelText('Message'), {
      target: { value: 'Customer has no email address' },
    });
    fireEvent.change(within(panel).getByLabelText('Level'), {
      target: { value: 'WARN' },
    });

    act(() => {
      const store = useEditorStore.getState();
      store.onConnect({
        source: 'trigger_webhook_1',
        target: 'condition_1',
        sourceHandle: null,
        targetHandle: null,
      });
      store.onConnect({
        source: 'condition_1',
        target: 'action_send_email_1',
        sourceHandle: 'true',
        targetHandle: null,
      });
      store.onConnect({
        source: 'condition_1',
        target: 'action_log_1',
        sourceHandle: 'false',
        targetHandle: null,
      });
    });

    const beforeSave = useEditorStore.getState();
    expect(beforeSave.edges).toHaveLength(3);
    expect(beforeSave.isDirty).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Workflow saved as version 2.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledTimes(1);
    expect(putSpy.mock.calls[0]?.[0]).toBe(`/workflows/${TEST_WORKFLOW_ID}`);
    const putPayload = putSpy.mock.calls[0]?.[1];
    expect(putPayload).toMatchObject({
      name: 'Customer onboarding',
      description: 'Welcome new customers',
      baseVersion: 1,
    });
    expect(JSON.stringify(putPayload)).not.toContain('"nodeType"');
    expect(JSON.stringify(putPayload)).not.toContain('"selected"');
    expect(JSON.stringify(putPayload)).not.toContain('"measured"');

    const savedDefinition = extractSavedDefinition(putPayload);
    expect(savedDefinition.settings).toEqual(EMPTY_WORKFLOW_DEFINITION.settings);
    expect(
      savedDefinition.nodes.map((node) => ({
        id: node.id,
        type: node.type,
        position: node.position,
      })),
    ).toEqual([
      { id: 'trigger_webhook_1', type: 'TRIGGER_WEBHOOK', position: { x: 80, y: 120 } },
      { id: 'condition_1', type: 'CONDITION', position: { x: 320, y: 120 } },
      { id: 'action_send_email_1', type: 'ACTION_SEND_EMAIL', position: { x: 560, y: 40 } },
      { id: 'action_log_1', type: 'ACTION_LOG', position: { x: 560, y: 200 } },
    ]);
    expect(beforeSave.nodes.map((node) => node.position)).toEqual(
      savedDefinition.nodes.map((node) => node.position),
    );
    expect(
      savedDefinition.nodes.map((node) => ({
        id: node.id,
        label: node.data.label,
        config: node.data.config,
      })),
    ).toEqual([
      {
        id: 'trigger_webhook_1',
        label: 'New customer webhook',
        config: { requireSignature: true },
      },
      {
        id: 'condition_1',
        label: 'Has email?',
        config: {
          logic: 'AND',
          rules: [{ left: '{{trigger.body.email}}', operator: 'IS_NOT_EMPTY' }],
        },
      },
      {
        id: 'action_send_email_1',
        label: 'Welcome email',
        config: {
          integrationId: '33333333-3333-4333-8333-333333333333',
          to: '{{trigger.body.email}}',
          subject: 'Welcome to Trigrid',
          body: 'Hi {{trigger.body.name}}, welcome!',
        },
      },
      {
        id: 'action_log_1',
        label: 'Missing email log',
        config: { message: 'Customer has no email address', level: 'WARN' },
      },
    ]);
    expect(
      savedDefinition.edges.map((edge) => ({
        source: edge.source,
        target: edge.target,
        sourceHandle: edge.sourceHandle ?? null,
      })),
    ).toEqual([
      { source: 'trigger_webhook_1', target: 'condition_1', sourceHandle: null },
      { source: 'condition_1', target: 'action_send_email_1', sourceHandle: 'true' },
      { source: 'condition_1', target: 'action_log_1', sourceHandle: 'false' },
    ]);
    expect(useEditorStore.getState().isDirty).toBe(false);

    getSpy.mockResolvedValueOnce(
      axiosResponse(
        workflowDetailEnvelope({
          name: 'Customer onboarding',
          description: 'Welcome new customers',
          status: 'DRAFT',
          latestVersion: 2,
          activeVersion: undefined,
          definition: savedDefinition,
        }),
      ),
    );
    cleanup();
    act(() => {
      useEditorStore.getState().resetGraph();
    });
    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    const reloadedCanvas = screen.getByRole('application', { name: 'Workflow canvas' });
    for (const label of [
      'New customer webhook',
      'Has email?',
      'Welcome email',
      'Missing email log',
    ]) {
      expect(await within(reloadedCanvas).findByText(label)).toBeInTheDocument();
    }
    await waitFor(() => {
      expect(reloadedCanvas.querySelectorAll('.react-flow__node')).toHaveLength(4);
    });

    const reloadedState = useEditorStore.getState();
    expect(reloadedState.isDirty).toBe(false);
    expect(reloadedState.selectedNodeId).toBeNull();
    expect(
      reloadedState.edges.map((edge) => ({
        id: edge.id,
        source: edge.source,
        target: edge.target,
        sourceHandle: edge.sourceHandle ?? null,
      })),
    ).toEqual(
      savedDefinition.edges.map((edge) => ({
        id: edge.id,
        source: edge.source,
        target: edge.target,
        sourceHandle: edge.sourceHandle ?? null,
      })),
    );
    expect(
      serializeWorkflowDefinition({
        nodes: reloadedState.nodes,
        edges: reloadedState.edges,
        settings: reloadedState.settings,
      }),
    ).toEqual(savedDefinition);
    expect(getSpy).toHaveBeenCalledTimes(2);
  });

  it('shows a serialization error and skips the update request when an edge handle is invalid', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    const putSpy = vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: workflowSummary({ latestVersion: 3 }),
        timestamp: '2026-12-19T10:05:00Z',
      }),
    );

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    act(() => {
      const store = useEditorStore.getState();
      store.setGraph(
        store.nodes,
        [
          {
            id: 'edge_bad',
            source: 'trigger_manual_1',
            target: 'action_log_1',
            sourceHandle: 'left',
          },
        ],
        store.settings,
      );
      store.updateNodeLabel('action_log_1', 'Audit log');
    });
    expect(useEditorStore.getState().isDirty).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText(
        'Cannot serialize edge "edge_bad": unsupported sourceHandle "left".',
      ),
    ).toBeInTheDocument();
    expect(putSpy).not.toHaveBeenCalled();
    expect(useEditorStore.getState().isDirty).toBe(true);
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    expect(screen.queryByText(/Workflow saved as version/)).not.toBeInTheDocument();
  });

  it('keeps the graph dirty when an edit lands while a save request is in flight', async () => {
    authenticate();
    mockWorkflowLoad({ definition: SIMPLE_WORKFLOW_DEFINITION });
    const pending = deferredResponse();
    const putSpy = vi.spyOn(apiClient, 'put').mockReturnValueOnce(pending.promise);

    renderAppAt(EDITOR_PATH);
    await waitForLoaded();

    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'First label');
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('button', { name: 'Saving...' })).toBeDisabled();

    act(() => {
      useEditorStore.getState().updateNodeLabel('action_log_1', 'Second label');
    });
    expect(useEditorStore.getState().isDirty).toBe(true);

    await act(async () => {
      pending.resolve(
        axiosResponse({
          success: true,
          data: workflowSummary({ latestVersion: 3 }),
          timestamp: '2026-12-19T10:05:00Z',
        }),
      );
      await pending.promise;
    });

    expect(await screen.findByText('Workflow saved as version 3.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledTimes(1);
    const savedDefinition = extractSavedDefinition(putSpy.mock.calls[0]?.[1]);
    const savedLog = savedDefinition.nodes.find((node) => node.id === 'action_log_1');
    expect(savedLog?.data.label).toBe('First label');

    const state = useEditorStore.getState();
    expect(state.isDirty).toBe(true);
    expect(state.nodes.find((node) => node.id === 'action_log_1')?.data.label).toBe(
      'Second label',
    );
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    expect(within(screen.getByRole('banner')).getByText('Unsaved changes')).toBeInTheDocument();
  });
});
