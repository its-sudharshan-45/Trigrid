import { create } from 'zustand';
import type { WorkflowEdge, WorkflowNode } from '../types/workflow';

type EditorState = {
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
  selectedNodeId: string | null;
  isDirty: boolean;
  setGraph: (nodes: WorkflowNode[], edges: WorkflowEdge[]) => void;
  selectNode: (nodeId: string | null) => void;
  markClean: () => void;
};

export const useEditorStore = create<EditorState>((set) => ({
  nodes: [],
  edges: [],
  selectedNodeId: null,
  isDirty: false,
  setGraph: (nodes, edges) => set({ nodes, edges, isDirty: true }),
  selectNode: (selectedNodeId) => set({ selectedNodeId }),
  markClean: () => set({ isDirty: false }),
}));

