import type { WorkflowNode } from '../../../types/workflow';

export type WorkflowNodeType = WorkflowNode['type'];
export type NodePaletteSectionId = 'triggers' | 'conditions' | 'actions';

export type NodePaletteItem = {
  type: WorkflowNodeType;
  label: string;
  description: string;
};

export type NodePaletteSection = {
  id: NodePaletteSectionId;
  label: string;
  items: NodePaletteItem[];
};

export const NODE_DRAG_MIME = 'application/reactflow';

const NODE_DEFINITIONS: Record<
  WorkflowNodeType,
  { label: string; description: string }
> = {
  TRIGGER_WEBHOOK: {
    label: 'Webhook trigger',
    description: 'Start when an incoming webhook request arrives.',
  },
  TRIGGER_MANUAL: {
    label: 'Manual trigger',
    description: 'Start when someone runs the workflow manually.',
  },
  TRIGGER_SCHEDULE: {
    label: 'Schedule trigger',
    description: 'Start on a recurring schedule.',
  },
  TRIGGER_APP_EVENT: {
    label: 'App event trigger',
    description: 'Start when an internal app event is published.',
  },
  CONDITION: {
    label: 'Condition',
    description: 'Branch the flow into true and false paths.',
  },
  ACTION_SEND_EMAIL: {
    label: 'Send email',
    description: 'Send an email using an integration.',
  },
  ACTION_HTTP_REQUEST: {
    label: 'HTTP request',
    description: 'Call an external HTTP endpoint.',
  },
  ACTION_DATABASE: {
    label: 'Database',
    description: 'Read, upsert, or delete a record.',
  },
  ACTION_NOTIFICATION: {
    label: 'Notification',
    description: 'Create an in-app notification.',
  },
  ACTION_DELAY: {
    label: 'Delay',
    description: 'Pause the workflow for a set duration.',
  },
  ACTION_LOG: {
    label: 'Log',
    description: 'Write a message to the execution log.',
  },
};

const SECTION_ORDER: NodePaletteSectionId[] = ['triggers', 'conditions', 'actions'];

const TRIGGER_NODE_TYPES: WorkflowNodeType[] = [
  'TRIGGER_WEBHOOK',
  'TRIGGER_MANUAL',
  'TRIGGER_SCHEDULE',
  'TRIGGER_APP_EVENT',
];

export function isTriggerNodeType(type: WorkflowNodeType): boolean {
  return TRIGGER_NODE_TYPES.includes(type);
}

const SECTION_DEFINITIONS: Record<
  NodePaletteSectionId,
  { label: string; types: WorkflowNodeType[] }
> = {
  triggers: {
    label: 'Triggers',
    types: TRIGGER_NODE_TYPES,
  },
  conditions: {
    label: 'Conditions',
    types: ['CONDITION'],
  },
  actions: {
    label: 'Actions',
    types: [
      'ACTION_SEND_EMAIL',
      'ACTION_HTTP_REQUEST',
      'ACTION_DATABASE',
      'ACTION_NOTIFICATION',
      'ACTION_DELAY',
      'ACTION_LOG',
    ],
  },
};

export const NODE_PALETTE_SECTIONS: NodePaletteSection[] = SECTION_ORDER.map((sectionId) => {
  const section = SECTION_DEFINITIONS[sectionId];
  return {
    id: sectionId,
    label: section.label,
    items: section.types.map((type) => ({ type, ...NODE_DEFINITIONS[type] })),
  };
});

export function findPaletteItem(type: string): NodePaletteItem | undefined {
  for (const section of NODE_PALETTE_SECTIONS) {
    const match = section.items.find((item) => item.type === type);
    if (match !== undefined) {
      return match;
    }
  }
  return undefined;
}
