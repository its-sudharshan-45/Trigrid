import type { Connection } from '@xyflow/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { createEditorNodeData } from '../features/editor/constants/nodeConfigDefaults';
import type { WorkflowNodeType } from '../features/editor/constants/nodePalette';
import { DEFAULT_WORKFLOW_SETTINGS } from '../features/editor/constants/workflowDefaults';
import type { EditorEdge } from '../features/editor/types/editorEdge';
import type { EditorNode } from '../features/editor/types/editorNode';
import { useEditorStore } from './editorStore';
import type { NewEditorNode } from './editorStore';

function getState() {
  return useEditorStore.getState();
}

function findNode(id: string): EditorNode {
  const node = getState().nodes.find((candidate) => candidate.id === id);
  if (node === undefined) {
    throw new Error(`Expected node "${id}" to exist.`);
  }
  return node;
}

function createNode(
  id: string,
  type: WorkflowNodeType,
  x = 0,
  y = 0,
): EditorNode {
  return {
    id,
    type,
    position: { x, y },
    data: createEditorNodeData(type, id),
  };
}

function createEdge(
  id: string,
  source: string,
  target: string,
  sourceHandle?: string,
): EditorEdge {
  return {
    id,
    source,
    target,
    ...(sourceHandle !== undefined ? { sourceHandle } : {}),
  };
}

function createConnection(
  source: string,
  target: string,
  overrides: Partial<Connection> = {},
): Connection {
  return {
    source,
    target,
    sourceHandle: null,
    targetHandle: null,
    ...overrides,
  };
}

function addNodeOrThrow(input: NewEditorNode): string {
  const nodeId = getState().addNode(input);
  if (nodeId === null) {
    throw new Error(`Expected to add a "${input.type}" node.`);
  }
  return nodeId;
}

describe('editorStore', () => {
  beforeEach(() => {
    useEditorStore.getState().resetGraph();
  });

  it('starts with an empty, clean graph and default workflow settings', () => {
    expect(getState()).toMatchObject({
      nodes: [],
      edges: [],
      settings: DEFAULT_WORKFLOW_SETTINGS,
      selectedNodeId: null,
      isDirty: false,
      nodeErrors: {},
    });
    expect(getState().settings).not.toBe(DEFAULT_WORKFLOW_SETTINGS);
  });

  it('adds typed nodes with unique IDs and marks the graph dirty', () => {
    const firstLogId = addNodeOrThrow({
      type: 'ACTION_LOG',
      label: 'Log',
      position: { x: 16, y: 32 },
    });
    const secondLogId = addNodeOrThrow({
      type: 'ACTION_LOG',
      label: 'Log',
      position: { x: 64, y: 32 },
    });
    const conditionId = addNodeOrThrow({
      type: 'CONDITION',
      label: 'Condition',
      position: { x: 112, y: 32 },
    });

    expect(firstLogId).toBe('action_log_1');
    expect(secondLogId).toBe('action_log_2');
    expect(conditionId).toBe('condition_1');

    const state = getState();
    expect(state.nodes).toHaveLength(3);
    expect(state.nodes[0]).toEqual({
      id: 'action_log_1',
      type: 'ACTION_LOG',
      position: { x: 16, y: 32 },
      data: {
        label: 'Log',
        nodeType: 'ACTION_LOG',
        config: { message: '', level: 'INFO' },
      },
    });
    expect(state.isDirty).toBe(true);
  });

  it.each([
    ['TRIGGER_WEBHOOK', {}],
    ['TRIGGER_MANUAL', {}],
    ['TRIGGER_SCHEDULE', { intervalSeconds: 300, timezone: 'UTC' }],
    ['TRIGGER_APP_EVENT', { eventName: 'USER_REGISTERED' }],
    [
      'CONDITION',
      { logic: 'AND', rules: [{ left: '', operator: 'EQUALS', right: '' }] },
    ],
    [
      'ACTION_SEND_EMAIL',
      { integrationId: '', to: '', subject: '', body: '' },
    ],
    ['ACTION_HTTP_REQUEST', { method: 'GET', url: '' }],
    ['ACTION_DATABASE', { operation: 'READ', collection: '', key: '' }],
    ['ACTION_NOTIFICATION', { title: '', message: '' }],
    ['ACTION_DELAY', { durationSeconds: 60 }],
    ['ACTION_LOG', { message: '', level: 'INFO' }],
  ] as const)('initializes default configuration for %s nodes', (type, expectedConfig) => {
    const id = addNodeOrThrow({
      type,
      label: type,
      position: { x: 0, y: 0 },
    });

    expect(findNode(id).data).toEqual({
      label: type,
      nodeType: type,
      config: expectedConfig,
    });
  });

  it('creates independent default config objects for each node', () => {
    const firstId = addNodeOrThrow({
      type: 'CONDITION',
      label: 'First',
      position: { x: 0, y: 0 },
    });
    const secondId = addNodeOrThrow({
      type: 'CONDITION',
      label: 'Second',
      position: { x: 0, y: 100 },
    });

    const firstData = findNode(firstId).data;
    const secondData = findNode(secondId).data;
    expect(firstData.nodeType).toBe('CONDITION');
    expect(secondData.nodeType).toBe('CONDITION');
    if (firstData.nodeType === 'CONDITION' && secondData.nodeType === 'CONDITION') {
      expect(firstData.config).not.toBe(secondData.config);
      expect(firstData.config.rules).not.toBe(secondData.config.rules);
    }
  });

  it('generates a node ID that does not collide with a loaded graph', () => {
    getState().setGraph([createNode('action_log_1', 'ACTION_LOG')], []);

    const newId = addNodeOrThrow({
      type: 'ACTION_LOG',
      label: 'Log',
      position: { x: 0, y: 0 },
    });

    expect(newId).toBe('action_log_2');
    expect(getState().isDirty).toBe(true);
  });

  it('updates node labels and marks the graph dirty only when the label changes', () => {
    getState().setGraph([createNode('log_1', 'ACTION_LOG')], []);
    getState().markClean();

    const previousNode = findNode('log_1');
    getState().updateNodeLabel('missing', 'Missing');
    getState().updateNodeLabel('log_1', 'log_1');
    expect(getState().isDirty).toBe(false);
    expect(findNode('log_1')).toBe(previousNode);

    getState().updateNodeLabel('log_1', 'Audit log');
    const updatedNode = findNode('log_1');
    expect(updatedNode.data.label).toBe('Audit log');
    expect(updatedNode.data.config).toBe(previousNode.data.config);
    expect(updatedNode.data.retry).toBe(previousNode.data.retry);
    expect(updatedNode).not.toBe(previousNode);
    expect(previousNode.data.label).toBe('log_1');
    expect(getState().isDirty).toBe(true);

    getState().markClean();
    getState().updateNodeLabel('log_1', 'Audit log');
    expect(getState().isDirty).toBe(false);
  });

  it('updates node config for the matching node type and preserves other data', () => {
    getState().setGraph(
      [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          position: { x: 0, y: 0 },
          data: {
            label: 'Log',
            nodeType: 'ACTION_LOG',
            config: { message: '', level: 'INFO' },
            retry: { maxRetries: 2 },
          },
        },
      ],
      [],
    );

    getState().updateNodeConfig('missing', 'ACTION_LOG', {
      message: 'Missing',
      level: 'WARN',
    });
    expect(getState().isDirty).toBe(false);

    getState().updateNodeConfig('log_1', 'ACTION_DELAY', { durationSeconds: 30 });
    let state = getState();
    expect(state.isDirty).toBe(false);
    expect(findNode('log_1').data).toMatchObject({
      nodeType: 'ACTION_LOG',
      config: { message: '', level: 'INFO' },
    });

    const currentNode = findNode('log_1');
    if (currentNode.data.nodeType !== 'ACTION_LOG') {
      throw new Error('Expected an action log node.');
    }
    getState().updateNodeConfig('log_1', 'ACTION_LOG', currentNode.data.config);
    expect(getState().isDirty).toBe(false);

    getState().updateNodeConfig('log_1', 'ACTION_LOG', {
      message: 'Workflow finished',
      level: 'WARN',
    });
    state = getState();
    const updatedNode = findNode('log_1');
    expect(updatedNode.data).toEqual({
      label: 'Log',
      nodeType: 'ACTION_LOG',
      config: { message: 'Workflow finished', level: 'WARN' },
      retry: { maxRetries: 2 },
    });
    expect(updatedNode).not.toBe(currentNode);
    expect(updatedNode.data).not.toBe(currentNode.data);
    expect(state.isDirty).toBe(true);
  });

  it('updates node measurements, selection, and position changes', () => {
    getState().setGraph([createNode('log_1', 'ACTION_LOG', 0, 0)], []);

    getState().onNodesChange([
      {
        id: 'log_1',
        type: 'dimensions',
        dimensions: { width: 240, height: 96 },
        setAttributes: true,
      },
    ]);
    let state = getState();
    expect(state.nodes[0]?.measured).toEqual({ width: 240, height: 96 });
    expect(state.nodes[0]?.width).toBe(240);
    expect(state.isDirty).toBe(false);

    getState().onNodesChange([
      { id: 'log_1', type: 'position', position: { x: 0, y: 0 }, dragging: true },
    ]);
    expect(getState().isDirty).toBe(false);

    getState().onNodesChange([
      { id: 'log_1', type: 'position', position: { x: 32, y: 48 }, dragging: true },
    ]);
    state = getState();
    expect(state.nodes[0]?.position).toEqual({ x: 32, y: 48 });
    expect(state.nodes[0]?.dragging).toBe(true);
    expect(state.isDirty).toBe(true);

    getState().markClean();
    getState().onNodesChange([
      { id: 'log_1', type: 'position', position: { x: 64, y: 80 }, dragging: false },
    ]);
    state = getState();
    expect(state.nodes[0]?.position).toEqual({ x: 64, y: 80 });
    expect(state.nodes[0]?.dragging).toBe(false);
    expect(state.isDirty).toBe(true);
  });

  it('marks the graph dirty for node add and replace changes and ignores no-op batches', () => {
    getState().setGraph([createNode('a', 'TRIGGER_WEBHOOK', 0, 0)], []);

    getState().onNodesChange([]);
    getState().onNodesChange([{ id: 'a', type: 'position' }]);
    getState().onNodesChange([
      { id: 'a', type: 'position', position: { x: 0, y: 0 }, dragging: false },
    ]);
    getState().onNodesChange([
      { id: 'missing', type: 'position', position: { x: 12, y: 12 } },
    ]);
    expect(getState().isDirty).toBe(false);

    const addedNode: EditorNode = {
      ...createNode('b', 'ACTION_LOG', 120, 40),
      selected: true,
    };
    getState().onNodesChange([{ type: 'add', item: addedNode }]);
    let state = getState();
    expect(state.nodes.map((node) => node.id)).toEqual(['a', 'b']);
    expect(state.selectedNodeId).toBe('b');
    expect(state.isDirty).toBe(true);

    getState().selectNode('a');
    const selectedTrigger = findNode('a');
    const logBeforeReplace = findNode('b');
    getState().markClean();

    getState().onNodesChange([
      {
        type: 'replace',
        id: 'a',
        item: {
          ...selectedTrigger,
          position: { x: 48, y: 32 },
          data: { ...selectedTrigger.data, label: 'Moved trigger' },
        },
      },
    ]);
    state = getState();
    expect(state.nodes.find((node) => node.id === 'a')).toMatchObject({
      position: { x: 48, y: 32 },
      data: { label: 'Moved trigger' },
      selected: true,
    });
    expect(state.nodes.find((node) => node.id === 'b')).toBe(logBeforeReplace);
    expect(state.selectedNodeId).toBe('a');
    expect(state.isDirty).toBe(true);
  });

  it('marks the graph dirty for edge add and replace changes and ignores no-op batches', () => {
    getState().setGraph(
      [
        createNode('a', 'TRIGGER_WEBHOOK'),
        createNode('b', 'ACTION_LOG'),
        createNode('c', 'ACTION_LOG'),
      ],
      [createEdge('e1', 'a', 'b')],
    );

    getState().onEdgesChange([]);
    getState().onEdgesChange([{ id: 'missing', type: 'remove' }]);
    getState().onEdgesChange([
      { id: 'missing', type: 'replace', item: createEdge('e2', 'b', 'c') },
    ]);
    expect(getState().edges).toEqual([createEdge('e1', 'a', 'b')]);
    expect(getState().isDirty).toBe(false);

    getState().onEdgesChange([
      { type: 'add', item: createEdge('e2', 'b', 'c') },
    ]);
    let state = getState();
    expect(state.edges.map((edge) => edge.id)).toEqual(['e1', 'e2']);
    expect(state.isDirty).toBe(true);

    getState().markClean();
    getState().onEdgesChange([
      { type: 'replace', id: 'e2', item: createEdge('e2', 'a', 'c') },
    ]);
    state = getState();
    expect(state.edges.find((edge) => edge.id === 'e2')).toMatchObject({
      source: 'a',
      target: 'c',
    });
    expect(state.isDirty).toBe(true);
  });

  it('tracks node selection from canvas changes without marking the graph dirty', () => {
    getState().setGraph(
      [createNode('a', 'TRIGGER_WEBHOOK'), createNode('b', 'ACTION_LOG')],
      [],
    );

    getState().onNodesChange([{ id: 'a', type: 'select', selected: true }]);
    let state = getState();
    expect(state.selectedNodeId).toBe('a');
    expect(state.nodes.find((node) => node.id === 'a')?.selected).toBe(true);
    expect(state.isDirty).toBe(false);

    getState().onNodesChange([
      { id: 'b', type: 'select', selected: true },
      { id: 'a', type: 'select', selected: false },
    ]);
    state = getState();
    expect(state.selectedNodeId).toBe('b');
    expect(state.nodes.find((node) => node.id === 'a')?.selected).toBe(false);
    expect(state.nodes.find((node) => node.id === 'b')?.selected).toBe(true);
    expect(state.isDirty).toBe(false);

    getState().onNodesChange([{ id: 'b', type: 'select', selected: false }]);
    expect(getState().selectedNodeId).toBeNull();
    expect(getState().isDirty).toBe(false);
  });

  it('selects and deselects nodes programmatically without marking the graph dirty', () => {
    getState().setGraph(
      [createNode('a', 'TRIGGER_WEBHOOK'), createNode('b', 'ACTION_LOG')],
      [],
    );

    getState().selectNode('a');
    let state = getState();
    expect(state.selectedNodeId).toBe('a');
    expect(state.nodes.find((node) => node.id === 'a')?.selected).toBe(true);
    expect(state.nodes.find((node) => node.id === 'b')?.selected).toBeUndefined();

    getState().selectNode('missing');
    state = getState();
    expect(state.selectedNodeId).toBeNull();
    expect(state.nodes.find((node) => node.id === 'a')?.selected).toBe(false);

    getState().selectNode('b');
    expect(getState().selectedNodeId).toBe('b');

    getState().selectNode(null);
    state = getState();
    expect(state.selectedNodeId).toBeNull();
    expect(state.nodes.every((node) => node.selected !== true)).toBe(true);
    expect(state.isDirty).toBe(false);
  });

  it('removes edges connected to a deleted node and clears its selection', () => {
    getState().setGraph(
      [
        createNode('a', 'TRIGGER_WEBHOOK'),
        createNode('b', 'ACTION_LOG'),
        createNode('c', 'ACTION_LOG'),
      ],
      [
        createEdge('e1', 'a', 'b'),
        createEdge('e2', 'b', 'c'),
        createEdge('e3', 'a', 'c'),
      ],
    );
    getState().selectNode('b');
    getState().onNodesChange([{ id: 'b', type: 'remove' }]);

    const state = getState();
    expect(state.nodes.map((node) => node.id)).toEqual(['a', 'c']);
    expect(state.edges.map((edge) => edge.id)).toEqual(['e3']);
    expect(state.selectedNodeId).toBeNull();
    expect(state.isDirty).toBe(true);

    getState().markClean();
    getState().onNodesChange([{ id: 'missing', type: 'remove' }]);
    expect(getState().isDirty).toBe(false);
  });

  it('connects valid nodes with edges and ignores duplicate connections', () => {
    const sourceId = addNodeOrThrow({
      type: 'TRIGGER_WEBHOOK',
      label: 'Webhook trigger',
      position: { x: 0, y: 0 },
    });
    const conditionId = addNodeOrThrow({
      type: 'CONDITION',
      label: 'Condition',
      position: { x: 200, y: 0 },
    });
    const emailId = addNodeOrThrow({
      type: 'ACTION_SEND_EMAIL',
      label: 'Send email',
      position: { x: 400, y: 0 },
    });
    const logId = addNodeOrThrow({
      type: 'ACTION_LOG',
      label: 'Log',
      position: { x: 400, y: 100 },
    });
    getState().markClean();

    getState().onConnect(createConnection(sourceId, conditionId));
    let state = getState();
    expect(state.edges).toHaveLength(1);
    expect(state.edges[0]).toMatchObject({
      id: `xy-edge__${sourceId}-${conditionId}`,
      source: sourceId,
      target: conditionId,
    });
    expect(state.edges[0]?.sourceHandle).toBeUndefined();
    expect(state.edges[0]?.targetHandle).toBeUndefined();
    expect(state.isDirty).toBe(true);

    getState().onConnect(
      createConnection(conditionId, emailId, { sourceHandle: 'true' }),
    );
    state = getState();
    expect(state.edges).toHaveLength(2);
    expect(state.edges[1]).toMatchObject({
      source: conditionId,
      target: emailId,
      sourceHandle: 'true',
    });

    getState().markClean();
    const edgesBeforeDuplicate = getState().edges;
    getState().onConnect(
      createConnection(conditionId, emailId, { sourceHandle: 'true' }),
    );
    state = getState();
    expect(state.edges).toBe(edgesBeforeDuplicate);
    expect(state.edges).toHaveLength(2);
    expect(state.isDirty).toBe(false);

    getState().onConnect(
      createConnection(conditionId, logId, { sourceHandle: 'false' }),
    );
    expect(getState().edges).toHaveLength(3);
    expect(getState().isDirty).toBe(true);
  });

  it('rejects a connection when the target already has an incoming edge', () => {
    getState().setGraph(
      [
        createNode('trigger', 'TRIGGER_WEBHOOK'),
        createNode('condition', 'CONDITION'),
        createNode('email', 'ACTION_SEND_EMAIL'),
      ],
      [
        createEdge('e1', 'trigger', 'condition'),
        createEdge('e2', 'condition', 'email', 'true'),
      ],
    );
    getState().markClean();

    const edgesBefore = getState().edges;
    getState().onConnect(
      createConnection('condition', 'email', { sourceHandle: 'false' }),
    );
    getState().onConnect(createConnection('trigger', 'condition'));

    const state = getState();
    expect(state.edges).toBe(edgesBefore);
    expect(state.edges).toHaveLength(2);
    expect(state.isDirty).toBe(false);
  });

  it('rejects connections with invalid handles, self-loops, missing nodes, or trigger targets', () => {
    getState().setGraph(
      [
        createNode('trigger', 'TRIGGER_WEBHOOK'),
        createNode('condition', 'CONDITION'),
        createNode('email', 'ACTION_SEND_EMAIL'),
      ],
      [],
    );
    getState().markClean();
    const edgesBefore = getState().edges;

    getState().onConnect(createConnection('condition', 'email'));
    getState().onConnect(
      createConnection('condition', 'email', { sourceHandle: 'maybe' }),
    );
    getState().onConnect(
      createConnection('trigger', 'condition', { sourceHandle: 'true' }),
    );
    getState().onConnect(createConnection('email', 'email'));
    getState().onConnect(createConnection('missing', 'email'));
    getState().onConnect(createConnection('email', 'missing'));
    getState().onConnect(createConnection('email', 'trigger'));

    const state = getState();
    expect(state.edges).toBe(edgesBefore);
    expect(state.edges).toEqual([]);
    expect(state.isDirty).toBe(false);

    getState().onConnect(
      createConnection('condition', 'email', { sourceHandle: 'true' }),
    );
    expect(getState().edges).toHaveLength(1);
    expect(getState().isDirty).toBe(true);
  });

  it('allows only one trigger node and rejects adding another', () => {
    const triggerId = addNodeOrThrow({
      type: 'TRIGGER_WEBHOOK',
      label: 'Webhook trigger',
      position: { x: 0, y: 0 },
    });
    getState().markClean();
    const nodesBefore = getState().nodes;

    const secondTriggerId = getState().addNode({
      type: 'TRIGGER_MANUAL',
      label: 'Manual trigger',
      position: { x: 0, y: 100 },
    });

    expect(secondTriggerId).toBeNull();
    expect(getState().nodes).toBe(nodesBefore);
    expect(getState().nodes).toHaveLength(1);
    expect(getState().isDirty).toBe(false);

    const logId = addNodeOrThrow({
      type: 'ACTION_LOG',
      label: 'Log',
      position: { x: 200, y: 0 },
    });
    expect(logId).toBe('action_log_1');
    expect(getState().isDirty).toBe(true);

    getState().onNodesChange([{ id: triggerId, type: 'remove' }]);
    const replacementId = addNodeOrThrow({
      type: 'TRIGGER_APP_EVENT',
      label: 'App event trigger',
      position: { x: 0, y: 0 },
    });
    expect(replacementId).toBe('trigger_app_event_1');
    expect(getState().nodes.map((node) => node.data.nodeType)).toEqual([
      'ACTION_LOG',
      'TRIGGER_APP_EVENT',
    ]);
  });

  it('handles edge selection and deletion changes', () => {
    getState().setGraph(
      [createNode('a', 'TRIGGER_WEBHOOK'), createNode('b', 'ACTION_LOG')],
      [createEdge('e1', 'a', 'b')],
    );

    getState().onEdgesChange([{ id: 'e1', type: 'select', selected: true }]);
    let state = getState();
    expect(state.edges[0]?.selected).toBe(true);
    expect(state.isDirty).toBe(false);

    getState().onEdgesChange([{ id: 'missing', type: 'remove' }]);
    expect(getState().isDirty).toBe(false);

    getState().onEdgesChange([{ id: 'e1', type: 'remove' }]);
    state = getState();
    expect(state.edges).toEqual([]);
    expect(state.isDirty).toBe(true);
  });

  it('replaces the graph cleanly and resets it back to the initial state', () => {
    getState().addNode({ type: 'ACTION_LOG', label: 'Log', position: { x: 0, y: 0 } });
    getState().selectNode('action_log_1');

    const selectedNode: EditorNode = {
      ...createNode('a', 'TRIGGER_WEBHOOK'),
      selected: true,
    };
    const selectedEdge: EditorEdge = {
      ...createEdge('e1', 'a', 'b'),
      selected: true,
    };

    getState().setGraph(
      [selectedNode, createNode('b', 'ACTION_LOG')],
      [selectedEdge],
    );
    let state = getState();
    expect(state.isDirty).toBe(false);
    expect(state.selectedNodeId).toBeNull();
    expect(state.nodes).toHaveLength(2);
    expect(state.nodes[0]?.selected).toBe(false);
    expect(state.edges[0]?.selected).toBe(false);

    getState().resetGraph();
    state = getState();
    expect(state.nodes).toEqual([]);
    expect(state.edges).toEqual([]);
    expect(state.settings).toEqual(DEFAULT_WORKFLOW_SETTINGS);
    expect(state.selectedNodeId).toBeNull();
    expect(state.isDirty).toBe(false);
    expect(state.nodeErrors).toEqual({});
  });

  it('clones loaded settings and clears node validation errors on graph replacement', () => {
    const settings = {
      timeoutSeconds: 45,
      retryPolicy: {
        maxRetries: 0,
        initialDelayMs: 0,
        multiplier: 1,
        maxDelayMs: 0,
        jitter: 0,
      },
    };

    getState().setNodeErrors({
      log_1: [{ code: 'MISSING_FIELD', message: "'message' is required" }],
    });
    getState().setGraph([createNode('log_1', 'ACTION_LOG')], [], settings);

    const state = getState();
    expect(state.settings).toEqual(settings);
    expect(state.settings).not.toBe(settings);
    expect(state.settings.retryPolicy).not.toBe(settings.retryPolicy);
    expect(state.nodeErrors).toEqual({});
  });

  it('stores, clears, and prunes node validation errors when a node is removed', () => {
    getState().setGraph(
      [createNode('log_1', 'ACTION_LOG'), createNode('log_2', 'ACTION_LOG')],
      [],
    );

    getState().setNodeErrors({
      log_1: [
        { code: 'MISSING_FIELD', message: "'message' is required" },
        { code: 'INVALID_EXPRESSION', message: "Unsupported expression '{{missing}}'" },
      ],
      log_2: [{ code: 'UNREACHABLE_NODE', message: 'Node is not connected to the trigger' }],
    });
    expect(getState().nodeErrors.log_1).toHaveLength(2);

    getState().onNodesChange([{ id: 'log_1', type: 'remove' }]);
    expect(getState().nodeErrors).toEqual({
      log_2: [{ code: 'UNREACHABLE_NODE', message: 'Node is not connected to the trigger' }],
    });
    expect(getState().isDirty).toBe(true);

    getState().clearNodeErrors();
    expect(getState().nodeErrors).toEqual({});
    const stateAfterClear = getState();
    getState().clearNodeErrors();
    expect(getState().nodeErrors).toBe(stateAfterClear.nodeErrors);

    getState().markClean();
    getState().onNodesChange([{ id: 'missing', type: 'remove' }]);
    expect(getState().nodeErrors).toEqual({});
  });
});
