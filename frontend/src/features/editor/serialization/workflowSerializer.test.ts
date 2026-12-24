import type { Connection } from '@xyflow/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ZodError } from 'zod';
import { useEditorStore } from '../../../stores/editorStore';
import type { NewEditorNode } from '../../../stores/editorStore';
import { SAMPLE_WORKFLOW_DEFINITION } from '../../../test/workflowFixtures';
import type { WorkflowDefinition, WorkflowNode } from '../../../types/workflow';
import { DEFAULT_RETRY_POLICY, DEFAULT_WORKFLOW_SETTINGS } from '../constants/workflowDefaults';
import type { EditorEdge } from '../types/editorEdge';
import type { EditorNode } from '../types/editorNode';
import { parseWorkflowDefinition } from './workflowDefinitionSchema';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from './workflowSerializer';

function findEditorNode(nodes: readonly EditorNode[], id: string): EditorNode {
  const node = nodes.find((candidate) => candidate.id === id);
  if (node === undefined) {
    throw new Error(`Expected node "${id}" to exist.`);
  }
  return node;
}

function findWorkflowNode(nodes: readonly WorkflowNode[], id: string): WorkflowNode {
  const node = nodes.find((candidate) => candidate.id === id);
  if (node === undefined) {
    throw new Error(`Expected node "${id}" to exist.`);
  }
  return node;
}

function findEdge(
  edges: readonly EditorEdge[],
  source: string,
  target: string,
): EditorEdge {
  const edge = edges.find(
    (candidate) => candidate.source === source && candidate.target === target,
  );
  if (edge === undefined) {
    throw new Error(`Expected edge "${source}" -> "${target}" to exist.`);
  }
  return edge;
}

function createConnection(
  source: string,
  target: string,
  sourceHandle: string | null = null,
): Connection {
  return {
    source,
    target,
    sourceHandle,
    targetHandle: null,
  };
}

describe('workflowSerializer', () => {
  it('round-trips every node type and strips React Flow runtime fields', () => {
    const graph = deserializeWorkflowDefinition(SAMPLE_WORKFLOW_DEFINITION);

    expect(graph.settings).toEqual(SAMPLE_WORKFLOW_DEFINITION.settings);
    expect(graph.nodes).toHaveLength(11);
    expect(graph.edges).toEqual(SAMPLE_WORKFLOW_DEFINITION.edges);

    const runtimeNodes: EditorNode[] = graph.nodes.map((node) => ({
      ...node,
      selected: true,
      dragging: true,
      measured: { width: 240, height: 96 },
      width: 240,
      height: 96,
      zIndex: 4,
    }));
    const runtimeEdges: EditorEdge[] = graph.edges.map((edge) => ({
      ...edge,
      selected: true,
      animated: true,
      type: 'smoothstep',
      data: { runtimeOnly: true },
      targetHandle: 'in',
    }));

    const serialized = serializeWorkflowDefinition({
      nodes: runtimeNodes,
      edges: runtimeEdges,
      settings: graph.settings,
    });

    expect(serialized).toEqual(SAMPLE_WORKFLOW_DEFINITION);

    const webhook = findWorkflowNode(serialized.nodes, 'webhook_1');
    expect(webhook).not.toHaveProperty('selected');
    expect(webhook).not.toHaveProperty('measured');
    expect(webhook).not.toHaveProperty('dragging');
    expect(webhook).not.toHaveProperty('width');
    expect(webhook).not.toHaveProperty('height');
    expect(webhook).not.toHaveProperty('zIndex');
    expect(webhook.data).not.toHaveProperty('nodeType');
    expect(webhook.data.retry).toEqual({ maxRetries: 1 });

    const plainEdge = serialized.edges.find((edge) => edge.id === 'edge_webhook_condition');
    expect(plainEdge).toEqual({
      id: 'edge_webhook_condition',
      source: 'webhook_1',
      target: 'condition_1',
    });
    expect(plainEdge).not.toHaveProperty('selected');
    expect(plainEdge).not.toHaveProperty('type');
    expect(plainEdge).not.toHaveProperty('data');
    expect(plainEdge).not.toHaveProperty('targetHandle');

    expect(serialized.settings).not.toBe(graph.settings);
    expect(serialized.settings.retryPolicy).not.toBe(graph.settings.retryPolicy);
    expect(runtimeNodes[0]).toHaveProperty('selected', true);
    expect(parseWorkflowDefinition(serialized)).toEqual(SAMPLE_WORKFLOW_DEFINITION);
  });

  it('defaults omitted settings on serialize and keeps explicit settings and partial retry intact', () => {
    const nodes: EditorNode[] = [
      {
        id: 'log_1',
        type: 'ACTION_LOG',
        position: { x: 12.5, y: -4 },
        data: {
          label: 'Audit log',
          nodeType: 'ACTION_LOG',
          config: { message: 'Saved {{trigger.body.id}}', level: 'WARN' },
          retry: { maxRetries: 2, initialDelayMs: 250 },
        },
      },
    ];
    const edges: EditorEdge[] = [
      {
        id: 'edge_null_handle',
        source: 'trigger_1',
        target: 'log_1',
        sourceHandle: null,
        type: 'smoothstep',
        selected: true,
      },
      {
        id: 'edge_true',
        source: 'condition_1',
        target: 'log_1',
        sourceHandle: 'true',
        targetHandle: 'target',
      },
      {
        id: 'edge_false',
        source: 'condition_1',
        target: 'log_1',
        sourceHandle: 'false',
      },
    ];

    const defaultSerialized = serializeWorkflowDefinition({ nodes, edges });
    expect(defaultSerialized).toEqual({
      schemaVersion: 1,
      settings: DEFAULT_WORKFLOW_SETTINGS,
      nodes: [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          position: { x: 12.5, y: -4 },
          data: {
            label: 'Audit log',
            config: { message: 'Saved {{trigger.body.id}}', level: 'WARN' },
            retry: { maxRetries: 2, initialDelayMs: 250 },
          },
        },
      ],
      edges: [
        { id: 'edge_null_handle', source: 'trigger_1', target: 'log_1' },
        {
          id: 'edge_true',
          source: 'condition_1',
          target: 'log_1',
          sourceHandle: 'true',
        },
        {
          id: 'edge_false',
          source: 'condition_1',
          target: 'log_1',
          sourceHandle: 'false',
        },
      ],
    });
    expect(defaultSerialized.settings).not.toBe(DEFAULT_WORKFLOW_SETTINGS);
    expect(defaultSerialized.settings.retryPolicy).not.toBe(DEFAULT_RETRY_POLICY);

    const settings = {
      timeoutSeconds: 45,
      retryPolicy: {
        maxRetries: 0,
        initialDelayMs: 0,
        multiplier: 1,
        maxDelayMs: 1000,
        jitter: 0,
      },
    };
    const customSerialized = serializeWorkflowDefinition({ nodes, edges, settings });
    expect(customSerialized.settings).toEqual(settings);
    expect(customSerialized.settings).not.toBe(settings);
    expect(customSerialized.settings.retryPolicy).not.toBe(settings.retryPolicy);
    expect(customSerialized.nodes).toEqual(defaultSerialized.nodes);
  });

  it('preserves unknown backend config fields while normalizing backend defaults', () => {
    const rawDefinition = {
      schemaVersion: 1,
      futureTopLevelFlag: true,
      nodes: [
        {
          id: 'webhook_1',
          type: 'TRIGGER_WEBHOOK',
          position: { x: 10, y: 20 },
          data: {
            label: 'Webhook',
            config: {
              requireSignature: true,
              dedupeIdenticalBodiesSeconds: 60,
              futureWebhookOption: 'keep',
            },
            retry: { maxRetries: 2 },
          },
        },
        {
          id: 'condition_1',
          type: 'CONDITION',
          position: { x: 300, y: 20 },
          data: {
            label: 'Age check',
            config: {
              logic: 'AND',
              rules: [
                {
                  left: '{{trigger.body.age}}',
                  operator: 'GREATER_THAN',
                  right: 18,
                  futureRuleOption: true,
                },
              ],
              futureConditionOption: 'keep',
            },
          },
        },
      ],
      edges: [
        {
          id: 'edge_1',
          source: 'webhook_1',
          target: 'condition_1',
          futureEdgeFlag: 'ignored',
        },
      ],
    };

    const graph = deserializeWorkflowDefinition(rawDefinition);

    expect(graph.settings).toEqual(DEFAULT_WORKFLOW_SETTINGS);
    expect(graph.settings).not.toBe(DEFAULT_WORKFLOW_SETTINGS);
    expect(graph.settings.retryPolicy).not.toBe(DEFAULT_RETRY_POLICY);
    expect(graph.edges).toEqual([{ id: 'edge_1', source: 'webhook_1', target: 'condition_1' }]);
    expect(graph.nodes[0]).not.toBe(rawDefinition.nodes[0]);
    expect(graph.nodes[0]?.data.config).not.toBe(rawDefinition.nodes[0]?.data.config);
    expect(graph.edges[0]).not.toBe(rawDefinition.edges[0]);

    const serialized = serializeWorkflowDefinition(graph);
    const expected = {
      schemaVersion: 1,
      settings: DEFAULT_WORKFLOW_SETTINGS,
      nodes: [
        {
          id: 'webhook_1',
          type: 'TRIGGER_WEBHOOK',
          position: { x: 10, y: 20 },
          data: {
            label: 'Webhook',
            config: {
              requireSignature: true,
              dedupeIdenticalBodiesSeconds: 60,
              futureWebhookOption: 'keep',
            },
            retry: { maxRetries: 2 },
          },
        },
        {
          id: 'condition_1',
          type: 'CONDITION',
          position: { x: 300, y: 20 },
          data: {
            label: 'Age check',
            config: {
              logic: 'AND',
              rules: [
                {
                  left: '{{trigger.body.age}}',
                  operator: 'GREATER_THAN',
                  right: 18,
                  futureRuleOption: true,
                },
              ],
              futureConditionOption: 'keep',
            },
          },
        },
      ],
      edges: [{ id: 'edge_1', source: 'webhook_1', target: 'condition_1' }],
    };

    expect(serialized).toEqual(expected);
    expect(parseWorkflowDefinition(serialized)).toEqual(expected);
  });

  it('deserializes missing collections to an empty graph with default settings', () => {
    const graph = deserializeWorkflowDefinition({ schemaVersion: 1 });

    expect(graph).toEqual({
      settings: DEFAULT_WORKFLOW_SETTINGS,
      nodes: [],
      edges: [],
    });
    expect(graph.settings).not.toBe(DEFAULT_WORKFLOW_SETTINGS);
    expect(graph.settings.retryPolicy).not.toBe(DEFAULT_RETRY_POLICY);
  });

  it.each(['left', 'TRUE', ''])(
    'rejects unsupported edge source handle "%s" during serialization',
    (sourceHandle) => {
      const edges: EditorEdge[] = [
        { id: 'edge_bad', source: 'a', target: 'b', sourceHandle },
      ];

      expect(() => serializeWorkflowDefinition({ nodes: [], edges })).toThrow(
        `Cannot serialize edge "edge_bad": unsupported sourceHandle "${sourceHandle}".`,
      );
    },
  );

  it.each([
    ['null document', null],
    ['wrong schema version', { schemaVersion: 2, nodes: [], edges: [] }],
    [
      'unknown node type',
      {
        schemaVersion: 1,
        nodes: [
          {
            id: 'future_1',
            type: 'ACTION_FUTURE',
            position: { x: 0, y: 0 },
            data: { label: 'Future', config: {} },
          },
        ],
        edges: [],
      },
    ],
    [
      'invalid edge handle',
      {
        schemaVersion: 1,
        nodes: [],
        edges: [{ id: 'e1', source: 'a', target: 'b', sourceHandle: 'left' }],
      },
    ],
  ] as Array<[string, unknown]>)('throws a ZodError when deserializing %s', (_label, value) => {
    expect(() => deserializeWorkflowDefinition(value)).toThrow(ZodError);
  });
});

describe('editorStore graph round trip', () => {
  beforeEach(() => {
    useEditorStore.getState().resetGraph();
  });

  afterEach(() => {
    useEditorStore.getState().resetGraph();
  });

  it('serializes store-backed graphs and reloads them without runtime fields', () => {
    const store = useEditorStore.getState();
    function addNode(input: NewEditorNode): string {
      const nodeId = store.addNode(input);
      if (nodeId === null) {
        throw new Error(`Expected to add a "${input.type}" node.`);
      }
      return nodeId;
    }

    const triggerId = addNode({
      type: 'TRIGGER_WEBHOOK',
      label: 'Incoming webhook',
      position: { x: 0, y: 40 },
    });
    const conditionId = addNode({
      type: 'CONDITION',
      label: 'Has email?',
      position: { x: 240, y: 40 },
    });
    const emailId = addNode({
      type: 'ACTION_SEND_EMAIL',
      label: 'Welcome email',
      position: { x: 480, y: 0 },
    });
    const logId = addNode({
      type: 'ACTION_LOG',
      label: 'Audit log',
      position: { x: 480, y: 120 },
    });

    store.updateNodeLabel(triggerId, 'New customer');
    store.updateNodeConfig(triggerId, 'TRIGGER_WEBHOOK', { requireSignature: true });
    store.updateNodeConfig(conditionId, 'CONDITION', {
      logic: 'AND',
      rules: [{ left: '{{trigger.body.email}}', operator: 'IS_NOT_EMPTY' }],
    });
    store.updateNodeConfig(emailId, 'ACTION_SEND_EMAIL', {
      integrationId: '33333333-3333-4333-8333-333333333333',
      to: '{{trigger.body.email}}',
      subject: 'Welcome',
      body: 'Hello {{trigger.body.name}}',
    });
    store.updateNodeConfig(logId, 'ACTION_LOG', { message: 'Sent', level: 'INFO' });

    store.onConnect(createConnection(triggerId, conditionId));
    store.onConnect(createConnection(conditionId, emailId, 'true'));
    store.onConnect(createConnection(conditionId, logId, 'false'));

    const edgesBeforeRuntime = useEditorStore.getState().edges;
    const triggerToCondition = findEdge(edgesBeforeRuntime, triggerId, conditionId);
    const conditionToEmail = findEdge(edgesBeforeRuntime, conditionId, emailId);
    const conditionToLog = findEdge(edgesBeforeRuntime, conditionId, logId);

    store.onNodesChange([
      {
        id: emailId,
        type: 'position',
        position: { x: 520, y: 16 },
        dragging: true,
      },
      {
        id: emailId,
        type: 'dimensions',
        dimensions: { width: 240, height: 88 },
        setAttributes: true,
      },
    ]);
    store.selectNode(conditionId);
    store.onEdgesChange([
      { id: conditionToEmail.id, type: 'select', selected: true },
    ]);
    expect(useEditorStore.getState().isDirty).toBe(true);

    const before = useEditorStore.getState();
    const definition = serializeWorkflowDefinition({
      nodes: before.nodes,
      edges: before.edges,
    });

    expect(definition.schemaVersion).toBe(1);
    expect(definition.settings).toEqual(DEFAULT_WORKFLOW_SETTINGS);
    expect(definition.nodes.map((node) => node.id)).toEqual([
      triggerId,
      conditionId,
      emailId,
      logId,
    ]);
    expect(findWorkflowNode(definition.nodes, triggerId)).toEqual({
      id: triggerId,
      type: 'TRIGGER_WEBHOOK',
      position: { x: 0, y: 40 },
      data: { label: 'New customer', config: { requireSignature: true } },
    });
    expect(findWorkflowNode(definition.nodes, conditionId)).toEqual({
      id: conditionId,
      type: 'CONDITION',
      position: { x: 240, y: 40 },
      data: {
        label: 'Has email?',
        config: {
          logic: 'AND',
          rules: [{ left: '{{trigger.body.email}}', operator: 'IS_NOT_EMPTY' }],
        },
      },
    });

    const serializedEmail = findWorkflowNode(definition.nodes, emailId);
    expect(serializedEmail.position).toEqual({ x: 520, y: 16 });
    expect(serializedEmail).not.toHaveProperty('selected');
    expect(serializedEmail).not.toHaveProperty('measured');
    expect(serializedEmail).not.toHaveProperty('dragging');
    expect(serializedEmail).not.toHaveProperty('width');
    expect(serializedEmail).not.toHaveProperty('height');
    expect(serializedEmail.data).not.toHaveProperty('nodeType');

    expect(definition.edges).toEqual([
      { id: triggerToCondition.id, source: triggerId, target: conditionId },
      {
        id: conditionToEmail.id,
        source: conditionId,
        target: emailId,
        sourceHandle: 'true',
      },
      {
        id: conditionToLog.id,
        source: conditionId,
        target: logId,
        sourceHandle: 'false',
      },
    ]);
    for (const edge of definition.edges) {
      expect(edge).not.toHaveProperty('selected');
      expect(edge).not.toHaveProperty('type');
      expect(edge).not.toHaveProperty('targetHandle');
    }

    const loaded = deserializeWorkflowDefinition(definition);
    expect(loaded.settings).toEqual(DEFAULT_WORKFLOW_SETTINGS);
    expect(loaded.nodes).toHaveLength(4);
    expect(loaded.edges).toEqual(definition.edges);

    useEditorStore.getState().resetGraph();
    useEditorStore.getState().setGraph(loaded.nodes, loaded.edges);
    const after = useEditorStore.getState();

    expect(after.isDirty).toBe(false);
    expect(after.selectedNodeId).toBeNull();
    expect(after.nodes.map((node) => node.id)).toEqual([
      triggerId,
      conditionId,
      emailId,
      logId,
    ]);
    expect(after.nodes.map((node) => node.position)).toEqual(
      before.nodes.map((node) => node.position),
    );
    expect(after.nodes.map((node) => node.data)).toEqual(
      before.nodes.map((node) => node.data),
    );
    expect(
      after.nodes.every(
        (node) =>
          node.selected === undefined &&
          node.measured === undefined &&
          node.dragging === undefined,
      ),
    ).toBe(true);

    const reserialized = serializeWorkflowDefinition({
      nodes: after.nodes,
      edges: after.edges,
      settings: loaded.settings,
    });
    expect(reserialized).toEqual(definition);
  });

  it('round-trips a loaded workflow with all node types and custom settings through the store', () => {
    const graph = deserializeWorkflowDefinition(SAMPLE_WORKFLOW_DEFINITION);
    useEditorStore.getState().setGraph(graph.nodes, graph.edges, graph.settings);

    const state = useEditorStore.getState();
    expect(state.isDirty).toBe(false);
    expect(state.settings).toEqual(SAMPLE_WORKFLOW_DEFINITION.settings);

    const serialized = serializeWorkflowDefinition({
      nodes: state.nodes,
      edges: state.edges,
      settings: state.settings,
    });

    expect(serialized).toEqual(SAMPLE_WORKFLOW_DEFINITION);
    expect(parseWorkflowDefinition(serialized)).toEqual(SAMPLE_WORKFLOW_DEFINITION);
  });

  it('keeps partial node retry overrides loaded through setGraph', () => {
    const definition: WorkflowDefinition = {
      schemaVersion: 1,
      settings: DEFAULT_WORKFLOW_SETTINGS,
      nodes: [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          position: { x: 5, y: 6 },
          data: {
            label: 'Audit log',
            config: { message: 'Saved', level: 'WARN' },
            retry: { maxRetries: 2 },
          },
        },
      ],
      edges: [],
    };

    const loaded = deserializeWorkflowDefinition(definition);
    useEditorStore.getState().setGraph(loaded.nodes, loaded.edges);
    const state = useEditorStore.getState();

    expect(state.isDirty).toBe(false);
    expect(findEditorNode(state.nodes, 'log_1').data.retry).toEqual({ maxRetries: 2 });
    expect(
      serializeWorkflowDefinition({
        nodes: state.nodes,
        edges: state.edges,
        settings: loaded.settings,
      }),
    ).toEqual(definition);
  });
});
