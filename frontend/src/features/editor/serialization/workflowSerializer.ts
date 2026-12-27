import type {
  RetryPolicy,
  WorkflowDefinition,
  WorkflowEdge,
  WorkflowNode,
} from '../../../types/workflow';
import type { WorkflowSettings } from '../constants/workflowDefaults';
import { createDefaultWorkflowSettings } from '../constants/workflowDefaults';
import type { WorkflowNodeType } from '../constants/nodePalette';
import type { EditorEdge } from '../types/editorEdge';
import type { EditorNode, EditorNodeDataFor, NodeConfigFor } from '../types/editorNode';
import { parseWorkflowDefinition } from './workflowDefinitionSchema';

export type SerializeWorkflowDefinitionInput = {
  nodes: readonly EditorNode[];
  edges: readonly EditorEdge[];
  settings?: WorkflowSettings;
};

export type WorkflowEditorGraph = {
  nodes: EditorNode[];
  edges: EditorEdge[];
  settings: WorkflowSettings;
};

function cloneSettings(settings: WorkflowSettings): WorkflowSettings {
  return {
    timeoutSeconds: settings.timeoutSeconds,
    retryPolicy: { ...settings.retryPolicy },
    ...(settings.variables ? { variables: { ...settings.variables } } : {}),
  };
}

function serializeNodeData<T extends WorkflowNodeType>(
  data: EditorNodeDataFor<T>,
): { label: string; config: NodeConfigFor<T>; retry?: Partial<RetryPolicy> } {
  const base = { label: data.label, config: data.config };
  return data.retry === undefined ? base : { ...base, retry: { ...data.retry } };
}

function serializeNode(node: EditorNode): WorkflowNode {
  const position = { x: node.position.x, y: node.position.y };
  const data = node.data;

  // Build each branch explicitly so React Flow runtime fields such as selected,
  // measured, dragging, width, and height never reach the persisted definition.
  switch (data.nodeType) {
    case 'TRIGGER_WEBHOOK':
      return {
        id: node.id,
        type: 'TRIGGER_WEBHOOK',
        position,
        data: serializeNodeData(data),
      };
    case 'TRIGGER_MANUAL':
      return {
        id: node.id,
        type: 'TRIGGER_MANUAL',
        position,
        data: serializeNodeData(data),
      };
    case 'TRIGGER_SCHEDULE':
      return {
        id: node.id,
        type: 'TRIGGER_SCHEDULE',
        position,
        data: serializeNodeData(data),
      };
    case 'TRIGGER_APP_EVENT':
      return {
        id: node.id,
        type: 'TRIGGER_APP_EVENT',
        position,
        data: serializeNodeData(data),
      };
    case 'CONDITION':
      return {
        id: node.id,
        type: 'CONDITION',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_SEND_EMAIL':
      return {
        id: node.id,
        type: 'ACTION_SEND_EMAIL',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_HTTP_REQUEST':
      return {
        id: node.id,
        type: 'ACTION_HTTP_REQUEST',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_OUTBOUND_WEBHOOK':
      return {
        id: node.id,
        type: 'ACTION_OUTBOUND_WEBHOOK',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_DATABASE':
      return {
        id: node.id,
        type: 'ACTION_DATABASE',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_NOTIFICATION':
      return {
        id: node.id,
        type: 'ACTION_NOTIFICATION',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_DELAY':
      return {
        id: node.id,
        type: 'ACTION_DELAY',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_LOG':
      return {
        id: node.id,
        type: 'ACTION_LOG',
        position,
        data: serializeNodeData(data),
      };
    case 'CONTROL_PARALLEL':
      return {
        id: node.id,
        type: 'CONTROL_PARALLEL',
        position,
        data: serializeNodeData(data),
      };
    case 'CONTROL_JOIN':
      return {
        id: node.id,
        type: 'CONTROL_JOIN',
        position,
        data: serializeNodeData(data),
      };
    case 'CONTROL_LOOP':
      return {
        id: node.id,
        type: 'CONTROL_LOOP',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_SET_VARIABLE':
      return {
        id: node.id,
        type: 'ACTION_SET_VARIABLE',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_TRANSFORM':
      return {
        id: node.id,
        type: 'ACTION_TRANSFORM',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_SUB_WORKFLOW':
      return {
        id: node.id,
        type: 'ACTION_SUB_WORKFLOW',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_GOOGLE_SHEETS':
      return {
        id: node.id,
        type: 'ACTION_GOOGLE_SHEETS',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_SLACK':
      return {
        id: node.id,
        type: 'ACTION_SLACK',
        position,
        data: serializeNodeData(data),
      };
    case 'ACTION_GITHUB':
      return {
        id: node.id,
        type: 'ACTION_GITHUB',
        position,
        data: serializeNodeData(data),
      };
  }
}

function serializeEdge(edge: EditorEdge): WorkflowEdge {
  const base: WorkflowEdge = {
    id: edge.id,
    source: edge.source,
    target: edge.target,
  };

  if (edge.sourceHandle === undefined || edge.sourceHandle === null) {
    return base;
  }
  if (
    edge.sourceHandle === 'true' ||
    edge.sourceHandle === 'false' ||
    edge.sourceHandle === 'body' ||
    edge.sourceHandle === 'done'
  ) {
    return { ...base, sourceHandle: edge.sourceHandle };
  }

  throw new Error(
    `Cannot serialize edge "${edge.id}": unsupported sourceHandle "${edge.sourceHandle}".`,
  );
}

function buildEditorNodeData<T extends WorkflowNodeType>(
  nodeType: T,
  label: string,
  config: NodeConfigFor<T>,
  retry: Partial<RetryPolicy> | undefined,
): EditorNodeDataFor<T> {
  return retry === undefined
    ? { label, nodeType, config }
    : { label, nodeType, config, retry: { ...retry } };
}

function deserializeNode(node: WorkflowNode): EditorNode {
  const id = node.id;
  const position = { x: node.position.x, y: node.position.y };

  switch (node.type) {
    case 'TRIGGER_WEBHOOK':
      return {
        id,
        type: 'TRIGGER_WEBHOOK',
        position,
        data: buildEditorNodeData(
          'TRIGGER_WEBHOOK',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'TRIGGER_MANUAL':
      return {
        id,
        type: 'TRIGGER_MANUAL',
        position,
        data: buildEditorNodeData(
          'TRIGGER_MANUAL',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'TRIGGER_SCHEDULE':
      return {
        id,
        type: 'TRIGGER_SCHEDULE',
        position,
        data: buildEditorNodeData(
          'TRIGGER_SCHEDULE',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'TRIGGER_APP_EVENT':
      return {
        id,
        type: 'TRIGGER_APP_EVENT',
        position,
        data: buildEditorNodeData(
          'TRIGGER_APP_EVENT',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'CONDITION':
      return {
        id,
        type: 'CONDITION',
        position,
        data: buildEditorNodeData(
          'CONDITION',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_SEND_EMAIL':
      return {
        id,
        type: 'ACTION_SEND_EMAIL',
        position,
        data: buildEditorNodeData(
          'ACTION_SEND_EMAIL',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_HTTP_REQUEST':
      return {
        id,
        type: 'ACTION_HTTP_REQUEST',
        position,
        data: buildEditorNodeData(
          'ACTION_HTTP_REQUEST',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_OUTBOUND_WEBHOOK':
      return {
        id,
        type: 'ACTION_OUTBOUND_WEBHOOK',
        position,
        data: buildEditorNodeData(
          'ACTION_OUTBOUND_WEBHOOK',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_DATABASE':
      return {
        id,
        type: 'ACTION_DATABASE',
        position,
        data: buildEditorNodeData(
          'ACTION_DATABASE',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_NOTIFICATION':
      return {
        id,
        type: 'ACTION_NOTIFICATION',
        position,
        data: buildEditorNodeData(
          'ACTION_NOTIFICATION',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_DELAY':
      return {
        id,
        type: 'ACTION_DELAY',
        position,
        data: buildEditorNodeData(
          'ACTION_DELAY',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_LOG':
      return {
        id,
        type: 'ACTION_LOG',
        position,
        data: buildEditorNodeData(
          'ACTION_LOG',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'CONTROL_PARALLEL':
      return {
        id,
        type: 'CONTROL_PARALLEL',
        position,
        data: buildEditorNodeData(
          'CONTROL_PARALLEL',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'CONTROL_JOIN':
      return {
        id,
        type: 'CONTROL_JOIN',
        position,
        data: buildEditorNodeData(
          'CONTROL_JOIN',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'CONTROL_LOOP':
      return {
        id,
        type: 'CONTROL_LOOP',
        position,
        data: buildEditorNodeData(
          'CONTROL_LOOP',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_SET_VARIABLE':
      return {
        id,
        type: 'ACTION_SET_VARIABLE',
        position,
        data: buildEditorNodeData(
          'ACTION_SET_VARIABLE',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_TRANSFORM':
      return {
        id,
        type: 'ACTION_TRANSFORM',
        position,
        data: buildEditorNodeData(
          'ACTION_TRANSFORM',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_SUB_WORKFLOW':
      return {
        id,
        type: 'ACTION_SUB_WORKFLOW',
        position,
        data: buildEditorNodeData(
          'ACTION_SUB_WORKFLOW',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_GOOGLE_SHEETS':
      return {
        id,
        type: 'ACTION_GOOGLE_SHEETS',
        position,
        data: buildEditorNodeData(
          'ACTION_GOOGLE_SHEETS',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_SLACK':
      return {
        id,
        type: 'ACTION_SLACK',
        position,
        data: buildEditorNodeData(
          'ACTION_SLACK',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
    case 'ACTION_GITHUB':
      return {
        id,
        type: 'ACTION_GITHUB',
        position,
        data: buildEditorNodeData(
          'ACTION_GITHUB',
          node.data.label,
          node.data.config,
          node.data.retry,
        ),
      };
  }
}

function deserializeEdge(edge: WorkflowEdge): EditorEdge {
  if (edge.sourceHandle === undefined) {
    return { id: edge.id, source: edge.source, target: edge.target };
  }
  return {
    id: edge.id,
    source: edge.source,
    target: edge.target,
    sourceHandle: edge.sourceHandle,
  };
}

/**
 * Converts the canvas graph into the typed, persisted workflow definition.
 * React Flow runtime state is stripped; omitted settings fall back to engine defaults.
 */
export function serializeWorkflowDefinition(
  input: SerializeWorkflowDefinitionInput,
): WorkflowDefinition {
  return {
    schemaVersion: 1,
    settings: cloneSettings(input.settings ?? createDefaultWorkflowSettings()),
    nodes: input.nodes.map(serializeNode),
    edges: input.edges.map(serializeEdge),
  };
}

/**
 * Validates a runtime-loaded definition with zod before converting it into a
 * canvas graph. Throws a ZodError when the document is malformed or uses an
 * unsupported node type.
 */
export function deserializeWorkflowDefinition(value: unknown): WorkflowEditorGraph {
  const definition = parseWorkflowDefinition(value);
  return {
    settings: cloneSettings(definition.settings),
    nodes: definition.nodes.map(deserializeNode),
    edges: definition.edges.map(deserializeEdge),
  };
}
