import type { Node } from '@xyflow/react';
import type { RetryPolicy, WorkflowNode } from '../../../types/workflow';
import type { WorkflowNodeType } from '../constants/nodePalette';

export type NodeConfigFor<T extends WorkflowNodeType> = Extract<
  WorkflowNode,
  { type: T }
>['data']['config'];

export type EditorNodeDataFor<T extends WorkflowNodeType> = {
  label: string;
  nodeType: T;
  config: NodeConfigFor<T>;
  retry?: Partial<RetryPolicy>;
};

export type EditorNodeData = {
  [T in WorkflowNodeType]: EditorNodeDataFor<T>;
}[WorkflowNodeType];

export type EditorNode = Node<EditorNodeData>;
