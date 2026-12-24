import type { ComponentType } from 'react';
import type { NodeProps, NodeTypes } from '@xyflow/react';
import type { WorkflowNodeType } from '../../constants/nodePalette';
import type { EditorNode } from '../../types/editorNode';
import { ActionNode } from './ActionNode';
import { ConditionNode } from './ConditionNode';
import { TriggerNode } from './TriggerNode';

type EditorNodeComponent = ComponentType<NodeProps<EditorNode>>;

const WORKFLOW_NODE_COMPONENTS = {
  TRIGGER_WEBHOOK: TriggerNode,
  TRIGGER_MANUAL: TriggerNode,
  TRIGGER_SCHEDULE: TriggerNode,
  TRIGGER_APP_EVENT: TriggerNode,
  CONDITION: ConditionNode,
  ACTION_SEND_EMAIL: ActionNode,
  ACTION_HTTP_REQUEST: ActionNode,
  ACTION_DATABASE: ActionNode,
  ACTION_NOTIFICATION: ActionNode,
  ACTION_DELAY: ActionNode,
  ACTION_LOG: ActionNode,
} satisfies Record<WorkflowNodeType, EditorNodeComponent>;

export const EDITOR_NODE_TYPES: NodeTypes = WORKFLOW_NODE_COMPONENTS;
