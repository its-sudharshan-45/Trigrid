import { describe, expect, it } from 'vitest';
import { createEditorNodeData } from '../constants/nodeConfigDefaults';
import type { WorkflowNodeType } from '../constants/nodePalette';
import type { EditorEdge } from '../types/editorEdge';
import type { EditorNode } from '../types/editorNode';
import { canConnect, hasTriggerNode } from './connectionRules';

function createNode(id: string, type: WorkflowNodeType): EditorNode {
  return {
    id,
    type,
    position: { x: 0, y: 0 },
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
  sourceHandle: string | null = null,
) {
  return { source, target, sourceHandle };
}

const trigger = createNode('trigger', 'TRIGGER_WEBHOOK');
const condition = createNode('condition', 'CONDITION');
const email = createNode('email', 'ACTION_SEND_EMAIL');
const log = createNode('log', 'ACTION_LOG');
const nodes: EditorNode[] = [trigger, condition, email, log];

describe('connectionRules', () => {
  it('allows valid trigger, condition, and action connections', () => {
    const triggerToCondition = createEdge('e1', 'trigger', 'condition');

    expect(canConnect(createConnection('trigger', 'condition'), nodes, [])).toBe(true);
    expect(canConnect(createConnection('condition', 'email', 'true'), nodes, [])).toBe(
      true,
    );
    expect(canConnect(createConnection('condition', 'log', 'false'), nodes, [])).toBe(
      true,
    );
    expect(
      canConnect(createConnection('condition', 'email', 'true'), nodes, [triggerToCondition]),
    ).toBe(true);
    expect(canConnect(createConnection('email', 'log'), nodes, [])).toBe(true);
  });

  it('allows one node to connect to multiple different targets', () => {
    const triggerToEmail = createEdge('e1', 'trigger', 'email');

    expect(canConnect(createConnection('trigger', 'log'), nodes, [triggerToEmail])).toBe(
      true,
    );
  });

  it('rejects connections with missing source or target nodes', () => {
    expect(canConnect(createConnection('missing', 'email'), nodes, [])).toBe(false);
    expect(canConnect(createConnection('trigger', 'missing'), nodes, [])).toBe(false);
  });

  it('rejects self-loops', () => {
    expect(canConnect(createConnection('email', 'email'), nodes, [])).toBe(false);
    expect(canConnect(createConnection('condition', 'condition', 'true'), nodes, [])).toBe(
      false,
    );
  });

  it('rejects connections into trigger nodes', () => {
    expect(canConnect(createConnection('email', 'trigger'), nodes, [])).toBe(false);
  });

  it('rejects a second incoming edge for a node', () => {
    const edges = [
      createEdge('e1', 'trigger', 'condition'),
      createEdge('e2', 'condition', 'email', 'true'),
    ];

    expect(canConnect(createConnection('condition', 'email', 'false'), nodes, edges)).toBe(
      false,
    );
    expect(canConnect(createConnection('trigger', 'condition'), nodes, edges)).toBe(false);
    expect(canConnect(createConnection('log', 'email'), nodes, edges)).toBe(false);
  });

  it('requires condition edges to use a true or false source handle', () => {
    expect(canConnect(createConnection('condition', 'email'), nodes, [])).toBe(false);
    expect(canConnect(createConnection('condition', 'email', ''), nodes, [])).toBe(false);
    expect(canConnect(createConnection('condition', 'email', 'TRUE'), nodes, [])).toBe(
      false,
    );
    expect(canConnect(createConnection('condition', 'email', 'maybe'), nodes, [])).toBe(
      false,
    );
  });

  it('rejects source handles on non-condition nodes', () => {
    expect(canConnect(createConnection('trigger', 'condition', 'true'), nodes, [])).toBe(
      false,
    );
    expect(canConnect(createConnection('email', 'log', 'false'), nodes, [])).toBe(false);
  });

  it('detects trigger nodes across all trigger types', () => {
    expect(hasTriggerNode([])).toBe(false);
    expect(hasTriggerNode([condition, email])).toBe(false);

    const triggerTypes: WorkflowNodeType[] = [
      'TRIGGER_WEBHOOK',
      'TRIGGER_MANUAL',
      'TRIGGER_SCHEDULE',
      'TRIGGER_APP_EVENT',
    ];
    for (const type of triggerTypes) {
      expect(hasTriggerNode([email, createNode('trigger', type)])).toBe(true);
    }
  });
});
