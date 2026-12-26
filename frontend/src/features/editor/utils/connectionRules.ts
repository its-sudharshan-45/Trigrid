import { isTriggerNodeType } from '../constants/nodePalette';
import type { EditorEdge } from '../types/editorEdge';
import type { EditorNode } from '../types/editorNode';

export type ConnectionCandidate = {
  source: string;
  target: string;
  sourceHandle?: string | null;
};

function findNode(nodes: readonly EditorNode[], nodeId: string): EditorNode | undefined {
  return nodes.find((node) => node.id === nodeId);
}

/**
 * A workflow must contain at most one trigger node. Loaded drafts may still
 * contain several, so this checks for the presence of any trigger rather than
 * assuming a valid graph.
 */
export function hasTriggerNode(nodes: readonly EditorNode[]): boolean {
  return nodes.some((node) => isTriggerNodeType(node.data.nodeType));
}

/**
 * Mirrors the MVP connection rules enforced by the backend validator so the
 * canvas only accepts edges that can form a valid workflow.
 */
export function canConnect(
  connection: ConnectionCandidate,
  nodes: readonly EditorNode[],
  edges: readonly EditorEdge[],
): boolean {
  const sourceNode = findNode(nodes, connection.source);
  const targetNode = findNode(nodes, connection.target);

  if (sourceNode === undefined || targetNode === undefined) {
    return false;
  }

  if (sourceNode.id === targetNode.id) {
    return false;
  }

  if (isTriggerNodeType(targetNode.data.nodeType)) {
    return false;
  }

  // Phase 6: CONTROL_JOIN is the merge point and accepts multiple incoming edges.
  if (
    targetNode.data.nodeType !== 'CONTROL_JOIN' &&
    edges.some((edge) => edge.target === targetNode.id)
  ) {
    return false;
  }

  const sourceHandle = connection.sourceHandle ?? null;
  if (sourceNode.data.nodeType === 'CONDITION') {
    return sourceHandle === 'true' || sourceHandle === 'false';
  }
  if (sourceNode.data.nodeType === 'CONTROL_LOOP') {
    if (sourceHandle !== 'body' && sourceHandle !== 'done') {
      return false;
    }
    // One body edge and one done edge per loop.
    return !edges.some(
      (edge) => edge.source === sourceNode.id && edge.sourceHandle === sourceHandle,
    );
  }

  return sourceHandle === null;
}
