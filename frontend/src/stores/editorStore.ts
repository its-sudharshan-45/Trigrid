import {
  addEdge,
  applyEdgeChanges as applyFlowEdgeChanges,
  applyNodeChanges as applyFlowNodeChanges,
} from '@xyflow/react';
import type { Connection, EdgeChange, NodeChange, NodeSelectionChange, XYPosition } from '@xyflow/react';
import { create } from 'zustand';
import { createEditorNodeData } from '../features/editor/constants/nodeConfigDefaults';
import { isTriggerNodeType } from '../features/editor/constants/nodePalette';
import type { WorkflowNodeType } from '../features/editor/constants/nodePalette';
import type { WorkflowSettings } from '../features/editor/constants/workflowDefaults';
import { createDefaultWorkflowSettings } from '../features/editor/constants/workflowDefaults';
import type { EditorEdge } from '../features/editor/types/editorEdge';
import type {
  EditorNode,
  EditorNodeData,
  NodeConfigFor,
} from '../features/editor/types/editorNode';
import type { NodeErrorsByNodeId } from '../features/editor/types/nodeValidation';
import { canConnect, hasTriggerNode } from '../features/editor/utils/connectionRules';

export type NewEditorNode = {
  type: WorkflowNodeType;
  label: string;
  position: XYPosition;
};

export type EditorState = {
  nodes: EditorNode[];
  edges: EditorEdge[];
  settings: WorkflowSettings;
  selectedNodeId: string | null;
  isDirty: boolean;
  nodeErrors: NodeErrorsByNodeId;
  addNode: (node: NewEditorNode) => string | null;
  updateNodeLabel: (nodeId: string, label: string) => void;
  updateNodeConfig: <T extends WorkflowNodeType>(
    nodeId: string,
    nodeType: T,
    config: NodeConfigFor<T>,
  ) => void;
  onNodesChange: (changes: NodeChange<EditorNode>[]) => void;
  onEdgesChange: (changes: EdgeChange<EditorEdge>[]) => void;
  onConnect: (connection: Connection) => void;
  selectNode: (nodeId: string | null) => void;
  setWorkflowVariables: (variables: Record<string, unknown> | undefined) => void;
  setGraph: (nodes: EditorNode[], edges: EditorEdge[], settings?: WorkflowSettings) => void;
  resetGraph: () => void;
  markClean: () => void;
  setNodeErrors: (errors: NodeErrorsByNodeId) => void;
  clearNodeErrors: () => void;
};

function cloneSettings(settings: WorkflowSettings): WorkflowSettings {
  return {
    timeoutSeconds: settings.timeoutSeconds,
    retryPolicy: { ...settings.retryPolicy },
    ...(settings.variables ? { variables: { ...settings.variables } } : {}),
  };
}

function omitNodeErrors(
  errors: NodeErrorsByNodeId,
  nodeIds: ReadonlySet<string>,
): NodeErrorsByNodeId {
  let changed = false;
  const remaining: NodeErrorsByNodeId = {};
  for (const [nodeId, nodeErrorList] of Object.entries(errors)) {
    if (nodeIds.has(nodeId)) {
      changed = true;
    } else {
      remaining[nodeId] = nodeErrorList;
    }
  }
  return changed ? remaining : errors;
}

function createNodeId(type: WorkflowNodeType, nodes: readonly EditorNode[]): string {
  const prefix = type.toLowerCase();
  const existingIds = new Set(nodes.map((node) => node.id));
  let counter = 1;
  let id = `${prefix}_${counter}`;
  while (existingIds.has(id)) {
    counter += 1;
    id = `${prefix}_${counter}`;
  }
  return id;
}

function resolveSelectedNodeId(
  previousSelectedNodeId: string | null,
  changes: readonly NodeChange<EditorNode>[],
  nextNodes: readonly EditorNode[],
): string | null {
  const selectedNodeIds = new Set(
    nextNodes.filter((node) => node.selected === true).map((node) => node.id),
  );

  const latestSelectionChange = [...changes]
    .reverse()
    .find(
      (change): change is NodeSelectionChange => change.type === 'select' && change.selected,
    );
  if (
    latestSelectionChange !== undefined &&
    selectedNodeIds.has(latestSelectionChange.id)
  ) {
    return latestSelectionChange.id;
  }

  if (previousSelectedNodeId !== null && selectedNodeIds.has(previousSelectedNodeId)) {
    return previousSelectedNodeId;
  }

  const lastSelectedNode = [...nextNodes].reverse().find((node) => node.selected === true);
  return lastSelectedNode?.id ?? null;
}

function nodeChangesModifyGraph(
  changes: readonly NodeChange<EditorNode>[],
  nodes: readonly EditorNode[],
): boolean {
  for (const change of changes) {
    switch (change.type) {
      case 'add':
      case 'replace':
        return true;
      case 'remove':
        if (nodes.some((node) => node.id === change.id)) {
          return true;
        }
        break;
      case 'position': {
        const node = nodes.find((candidate) => candidate.id === change.id);
        if (
          node !== undefined &&
          change.position !== undefined &&
          (node.position.x !== change.position.x || node.position.y !== change.position.y)
        ) {
          return true;
        }
        break;
      }
      case 'dimensions':
      case 'select':
        break;
    }
  }
  return false;
}

function edgeChangesModifyGraph(
  changes: readonly EdgeChange<EditorEdge>[],
  edges: readonly EditorEdge[],
): boolean {
  for (const change of changes) {
    switch (change.type) {
      case 'add':
        return true;
      case 'remove':
      case 'replace':
        if (edges.some((edge) => edge.id === change.id)) {
          return true;
        }
        break;
      case 'select':
        break;
    }
  }
  return false;
}

export const useEditorStore = create<EditorState>((set, get) => ({
  nodes: [],
  edges: [],
  settings: createDefaultWorkflowSettings(),
  selectedNodeId: null,
  isDirty: false,
  nodeErrors: {},

  addNode: (input) => {
    const currentNodes = get().nodes;
    if (isTriggerNodeType(input.type) && hasTriggerNode(currentNodes)) {
      return null;
    }

    const id = createNodeId(input.type, currentNodes);
    const node: EditorNode = {
      id,
      type: input.type,
      position: input.position,
      data: createEditorNodeData(input.type, input.label),
    };

    set((state) => ({
      nodes: [...state.nodes, node],
      isDirty: true,
    }));

    return id;
  },

  updateNodeLabel: (nodeId, label) => {
    set((state) => {
      const target = state.nodes.find((node) => node.id === nodeId);
      if (target === undefined || target.data.label === label) {
        return state;
      }

      return {
        nodes: state.nodes.map((node) =>
          node.id === nodeId ? { ...node, data: { ...node.data, label } } : node,
        ),
        isDirty: true,
      };
    });
  },

  updateNodeConfig: (nodeId, nodeType, config) => {
    set((state) => {
      const target = state.nodes.find((node) => node.id === nodeId);
      if (
        target === undefined ||
        target.data.nodeType !== nodeType ||
        target.data.config === config
      ) {
        return state;
      }

      const nodes = state.nodes.map((node) => {
        if (node.id !== nodeId) {
          return node;
        }
        return {
          ...node,
          data: { ...node.data, config } as EditorNodeData,
        };
      });

      return { nodes, isDirty: true };
    });
  },

  onNodesChange: (changes) => {
    set((state) => {
      if (changes.length === 0) {
        return state;
      }

      const nodes = applyFlowNodeChanges(changes, state.nodes);
      const removedNodeIds = new Set(
        changes
          .filter((change) => change.type === 'remove')
          .map((change) => change.id),
      );
      const edges =
        removedNodeIds.size === 0
          ? state.edges
          : state.edges.filter(
              (edge) =>
                !removedNodeIds.has(edge.source) && !removedNodeIds.has(edge.target),
            );

      const nodeErrors = omitNodeErrors(state.nodeErrors, removedNodeIds);
      return {
        nodes,
        edges,
        selectedNodeId: resolveSelectedNodeId(state.selectedNodeId, changes, nodes),
        isDirty: state.isDirty || nodeChangesModifyGraph(changes, state.nodes),
        nodeErrors,
      };
    });
  },

  onEdgesChange: (changes) => {
    set((state) => {
      if (changes.length === 0) {
        return state;
      }

      const edges = applyFlowEdgeChanges(changes, state.edges);
      return {
        edges,
        isDirty: state.isDirty || edgeChangesModifyGraph(changes, state.edges),
      };
    });
  },

  onConnect: (connection) => {
    set((state) => {
      if (!canConnect(connection, state.nodes, state.edges)) {
        return state;
      }

      const edges = addEdge(connection, state.edges);
      if (edges === state.edges) {
        return state;
      }

      return {
        edges,
        isDirty: true,
      };
    });
  },

  selectNode: (nodeId) => {
    set((state) => {
      const selectedNodeId =
        nodeId !== null && state.nodes.some((node) => node.id === nodeId) ? nodeId : null;
      const selectionMatches = state.nodes.every(
        (node) => (node.selected === true) === (node.id === selectedNodeId),
      );
      if (state.selectedNodeId === selectedNodeId && selectionMatches) {
        return state;
      }

      return {
        selectedNodeId,
        nodes: state.nodes.map((node) => {
          const isSelected = node.id === selectedNodeId;
          if ((node.selected === true) === isSelected) {
            return node;
          }
          return { ...node, selected: isSelected };
        }),
      };
    });
  },

  setWorkflowVariables: (variables) => {
    set((state) => {
      const settings = { ...state.settings };
      if (variables && Object.keys(variables).length > 0) {
        settings.variables = variables;
      } else {
        delete settings.variables;
      }
      return { settings, isDirty: true };
    });
  },

  setGraph: (nodes, edges, settings) => {
    set({
      nodes: nodes.map((node) =>
        node.selected === true ? { ...node, selected: false } : node,
      ),
      edges: edges.map((edge) =>
        edge.selected === true ? { ...edge, selected: false } : edge,
      ),
      settings:
        settings === undefined ? createDefaultWorkflowSettings() : cloneSettings(settings),
      selectedNodeId: null,
      isDirty: false,
      nodeErrors: {},
    });
  },

  resetGraph: () => {
    set({
      nodes: [],
      edges: [],
      settings: createDefaultWorkflowSettings(),
      selectedNodeId: null,
      isDirty: false,
      nodeErrors: {},
    });
  },

  markClean: () => {
    set({ isDirty: false });
  },

  setNodeErrors: (errors) => {
    set({ nodeErrors: errors });
  },

  clearNodeErrors: () => {
    set((state) => (Object.keys(state.nodeErrors).length === 0 ? state : { nodeErrors: {} }));
  },
}));
