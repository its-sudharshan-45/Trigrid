import { describe, expect, it } from 'vitest';
import { createEditorNodeData } from './constants/nodeConfigDefaults';
import { NODE_PALETTE_SECTIONS, type WorkflowNodeType } from './constants/nodePalette';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from './serialization/workflowSerializer';
import { parseWorkflowDefinition } from './serialization/workflowDefinitionSchema';
import type { EditorEdge } from './types/editorEdge';
import type { EditorNode } from './types/editorNode';

function createNode(id: string, type: WorkflowNodeType): EditorNode {
  return {
    id,
    type,
    position: { x: 0, y: 0 },
    data: createEditorNodeData(type, id),
  };
}

function createEdge(id: string, source: string, target: string): EditorEdge {
  return { id, source, target };
}

describe('phase 7 outbound webhook palette and defaults', () => {
  it('lists the outbound webhook node in the actions section with POST default', () => {
    const actions = NODE_PALETTE_SECTIONS.find((section) => section.id === 'actions');
    expect(actions?.items.map((item) => item.type)).toContain('ACTION_OUTBOUND_WEBHOOK');

    const node = createNode('hook_1', 'ACTION_OUTBOUND_WEBHOOK');
    expect(node.data.nodeType).toBe('ACTION_OUTBOUND_WEBHOOK');
    if (node.data.nodeType === 'ACTION_OUTBOUND_WEBHOOK') {
      expect(node.data.config).toEqual({ method: 'POST', url: '' });
    }
  });
});

describe('phase 7 serialization', () => {
  it('round-trips outbound webhook config and webhook dedupe settings', () => {
    const webhook = createNode('trig_1', 'TRIGGER_WEBHOOK');
    if (webhook.data.nodeType === 'TRIGGER_WEBHOOK') {
      webhook.data.config = { requireSignature: true, dedupeIdenticalBodiesSeconds: 60 };
    }
    const hook = createNode('hook_1', 'ACTION_OUTBOUND_WEBHOOK');
    if (hook.data.nodeType === 'ACTION_OUTBOUND_WEBHOOK') {
      hook.data.config = {
        method: 'PUT',
        url: '/orders/{{trigger.body.id}}',
        integrationId: '66666666-6666-4666-8666-666666666666',
        headers: { 'X-Source': 'trigrid' },
        body: { event: 'order.updated', id: '{{trigger.body.id}}' },
        timeoutMs: 5000,
      };
    }
    const nodes = [webhook, hook];
    const edges = [createEdge('e1', 'trig_1', 'hook_1')];

    const serialized = serializeWorkflowDefinition({ nodes, edges });
    const hookNode = serialized.nodes.find((node) => node.type === 'ACTION_OUTBOUND_WEBHOOK');
    expect(hookNode?.data.config).toMatchObject({ method: 'PUT', timeoutMs: 5000 });

    const roundTripped = deserializeWorkflowDefinition(serialized);
    const restored = roundTripped.nodes.find((node) => node.id === 'hook_1');
    expect(restored?.data.nodeType).toBe('ACTION_OUTBOUND_WEBHOOK');
    if (restored?.data.nodeType === 'ACTION_OUTBOUND_WEBHOOK') {
      expect(restored.data.config.method).toBe('PUT');
      expect(restored.data.config.headers).toEqual({ 'X-Source': 'trigrid' });
    }
    const restoredTrigger = roundTripped.nodes.find((node) => node.id === 'trig_1');
    if (restoredTrigger?.data.nodeType === 'TRIGGER_WEBHOOK') {
      expect(restoredTrigger.data.config.dedupeIdenticalBodiesSeconds).toBe(60);
    }
  });

  it('rejects GET for outbound webhooks in the runtime schema', () => {
    expect(() =>
      parseWorkflowDefinition({
        schemaVersion: 1,
        settings: { timeoutSeconds: 300 },
        nodes: [
          {
            id: 'hook_1',
            type: 'ACTION_OUTBOUND_WEBHOOK',
            position: { x: 0, y: 0 },
            data: { label: 'Hook', config: { method: 'GET', url: 'https://example.com/hook' } },
          },
        ],
        edges: [],
      }),
    ).toThrow();
  });
});
