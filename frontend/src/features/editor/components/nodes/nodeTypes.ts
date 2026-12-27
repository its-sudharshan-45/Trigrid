import type { ComponentType } from 'react';
import type { NodeProps, NodeTypes } from '@xyflow/react';
import type { WorkflowNodeType } from '../../constants/nodePalette';
import type { EditorNode } from '../../types/editorNode';
import { ActionNode } from './ActionNode';
import { ConditionNode } from './ConditionNode';
import { LoopNode } from './LoopNode';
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
  ACTION_OUTBOUND_WEBHOOK: ActionNode,
  ACTION_DATABASE: ActionNode,
  ACTION_NOTIFICATION: ActionNode,
  ACTION_DELAY: ActionNode,
  ACTION_LOG: ActionNode,
  CONTROL_PARALLEL: ActionNode,
  CONTROL_JOIN: ActionNode,
  CONTROL_LOOP: LoopNode,
  ACTION_SET_VARIABLE: ActionNode,
  ACTION_TRANSFORM: ActionNode,
  ACTION_SUB_WORKFLOW: ActionNode,
  ACTION_GOOGLE_SHEETS: ActionNode,
  ACTION_SLACK: ActionNode,
  ACTION_GITHUB: ActionNode,
} satisfies Record<WorkflowNodeType, EditorNodeComponent>;

export const EDITOR_NODE_TYPES: NodeTypes = WORKFLOW_NODE_COMPONENTS;
