import { beforeEach, describe, expect, it } from 'vitest';
import { createEditorNodeData } from './constants/nodeConfigDefaults';
import { NODE_PALETTE_SECTIONS, type WorkflowNodeType } from './constants/nodePalette';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from './serialization/workflowSerializer';
import { canConnect } from './utils/connectionRules';
import type { EditorEdge } from './types/editorEdge';
import type { EditorNode } from './types/editorNode';
import { useEditorStore } from '../../stores/editorStore';

function createNode(id: string, type: WorkflowNodeType): EditorNode {
  return {
    id,
    type,
    position: { x: 0, y: 0 },
    data: createEditorNodeData(type, id),
  };
}

function createEdge(id: string, source: string, target: string, sourceHandle?: string): EditorEdge {
  return { id, source, target, ...(sourceHandle !== undefined ? { sourceHandle } : {}) };
}

function conn(source: string, target: string, sourceHandle: string | null = null) {
  return { source, target, sourceHandle };
}

describe('phase 6 connection rules', () => {
  const nodes: EditorNode[] = [
    createNode('trigger', 'TRIGGER_MANUAL'),
    createNode('par', 'CONTROL_PARALLEL'),
    createNode('join', 'CONTROL_JOIN'),
    createNode('loop', 'CONTROL_LOOP'),
    createNode('logA', 'ACTION_LOG'),
    createNode('logB', 'ACTION_LOG'),
    createNode('logDone', 'ACTION_LOG'),
  ];

  it('allows multiple incoming edges into a join node only', () => {
    const edges = [createEdge('e1', 'logA', 'join')];
    expect(canConnect(conn('logB', 'join'), nodes, edges)).toBe(true);
    expect(canConnect(conn('logB', 'logA'), nodes, [createEdge('e0', 'par', 'logA')])).toBe(false);
  });

  it('loop edges require body/done handles and at most one of each', () => {
    expect(canConnect(conn('loop', 'logA'), nodes, [])).toBe(false);
    expect(canConnect(conn('loop', 'logA', 'body'), nodes, [])).toBe(true);
    expect(canConnect(conn('loop', 'logDone', 'done'), nodes, [])).toBe(true);
    const withBody = [createEdge('e1', 'loop', 'logA', 'body')];
    expect(canConnect(conn('loop', 'logB', 'body'), nodes, withBody)).toBe(false);
    expect(canConnect(conn('loop', 'logDone', 'done'), nodes, withBody)).toBe(true);
  });

  it('parallel node fans out with a plain handle', () => {
    expect(canConnect(conn('par', 'logA'), nodes, [])).toBe(true);
    expect(canConnect(conn('par', 'logB'), nodes, [createEdge('e1', 'par', 'logA')])).toBe(true);
    expect(canConnect(conn('par', 'logA', 'true'), nodes, [])).toBe(false);
  });
});

describe('phase 6 palette', () => {
  it('lists advanced nodes in their own section', () => {
    const advanced = NODE_PALETTE_SECTIONS.find((section) => section.id === 'advanced');
    expect(advanced?.items.map((item) => item.type)).toEqual(
      expect.arrayContaining([
        'CONTROL_PARALLEL',
        'CONTROL_JOIN',
        'CONTROL_LOOP',
        'ACTION_SET_VARIABLE',
        'ACTION_TRANSFORM',
        'ACTION_SUB_WORKFLOW',
      ]),
    );
  });
});

describe('phase 6 serialization round trip', () => {
  it('preserves loop, parallel, join, sub-workflow nodes and settings variables', () => {
    const nodes: EditorNode[] = [
      createNode('trig_1', 'TRIGGER_MANUAL'),
      createNode('loop_1', 'CONTROL_LOOP'),
      createNode('par_1', 'CONTROL_PARALLEL'),
      createNode('join_1', 'CONTROL_JOIN'),
      createNode('sub_1', 'ACTION_SUB_WORKFLOW'),
      createNode('log_1', 'ACTION_LOG'),
    ];
    const edges: EditorEdge[] = [
      createEdge('e1', 'trig_1', 'loop_1'),
      createEdge('e2', 'loop_1', 'par_1', 'done'),
      createEdge('e3', 'par_1', 'join_1'),
      createEdge('e4', 'join_1', 'sub_1'),
      createEdge('e5', 'sub_1', 'log_1'),
    ];
    const settings = {
      timeoutSeconds: 300,
      retryPolicy: {
        maxRetries: 3,
        initialDelayMs: 2000,
        multiplier: 2,
        maxDelayMs: 60000,
        jitter: 0.2,
      },
      variables: { prefix: 'Hi' },
    };

    const serialized = serializeWorkflowDefinition({ nodes, edges, settings });
    expect(serialized.settings.variables).toEqual({ prefix: 'Hi' });
    expect(serialized.nodes.map((node) => node.type)).toContain('CONTROL_LOOP');
    expect(serialized.edges.find((edge) => edge.id === 'e2')?.sourceHandle).toBe('done');

    const roundTripped = deserializeWorkflowDefinition(serialized);
    expect(roundTripped.settings.variables).toEqual({ prefix: 'Hi' });
    expect(roundTripped.nodes.map((node) => node.type)).toEqual(
      expect.arrayContaining(['CONTROL_PARALLEL', 'CONTROL_JOIN', 'ACTION_SUB_WORKFLOW']),
    );
    expect(roundTripped.edges.find((edge) => edge.id === 'e2')?.sourceHandle).toBe('done');
  });

  it('rejects unknown source handles in the runtime schema', () => {
    expect(() =>
      deserializeWorkflowDefinition({
        schemaVersion: 1,
        settings: { timeoutSeconds: 300 },
        nodes: [],
        edges: [{ id: 'e1', source: 'a', target: 'b', sourceHandle: 'maybe' }],
      }),
    ).toThrow();
  });
});

describe('editorStore workflow variables', () => {
  beforeEach(() => {
    useEditorStore.getState().resetGraph();
  });

  it('sets and clears workflow-level variables and marks dirty', () => {
    useEditorStore.getState().setWorkflowVariables({ prefix: 'Hi' });
    expect(useEditorStore.getState().settings.variables).toEqual({ prefix: 'Hi' });
    expect(useEditorStore.getState().isDirty).toBe(true);

    useEditorStore.getState().setWorkflowVariables({});
    expect(useEditorStore.getState().settings.variables).toBeUndefined();
  });
});
