import type { WorkflowNode } from '../../../types/workflow';

export type WorkflowNodeType = WorkflowNode['type'];
export type NodePaletteSectionId =
  | 'triggers'
  | 'conditions'
  | 'actions'
  | 'applications'
  | 'advanced';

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
  ACTION_OUTBOUND_WEBHOOK: {
    label: 'Outbound webhook',
    description: 'Send an event payload to an external URL.',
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
  CONTROL_PARALLEL: {
    label: 'Parallel branches',
    description: 'Run each outgoing branch concurrently, then join.',
  },
  CONTROL_JOIN: {
    label: 'Join',
    description: 'Wait for parallel branches to finish, then continue.',
  },
  CONTROL_LOOP: {
    label: 'Loop',
    description: 'Repeat body nodes for each item in an array.',
  },
  ACTION_SET_VARIABLE: {
    label: 'Set variable',
    description: 'Store values as workflow variables for later nodes.',
  },
  ACTION_TRANSFORM: {
    label: 'Transform',
    description: 'Build a new object with template assignments and string operations.',
  },
  ACTION_SUB_WORKFLOW: {
    label: 'Sub-workflow',
    description: 'Run another active workflow you own and use its outputs.',
  },
  ACTION_GOOGLE_SHEETS: {
    label: 'Google Sheets',
    description: 'Read, append, update, or create spreadsheets via a connected account.',
  },
  ACTION_SLACK: {
    label: 'Slack',
    description: 'List channels and post messages via a connected account.',
  },
  ACTION_GITHUB: {
    label: 'GitHub',
    description: 'List repositories/issues and create issues or comments.',
  },
};

const SECTION_ORDER: NodePaletteSectionId[] = [
  'triggers',
  'conditions',
  'actions',
  'applications',
  'advanced',
];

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
      'ACTION_OUTBOUND_WEBHOOK',
      'ACTION_DATABASE',
      'ACTION_NOTIFICATION',
      'ACTION_DELAY',
      'ACTION_LOG',
    ],
  },
  applications: {
    label: 'Applications',
    types: ['ACTION_GOOGLE_SHEETS', 'ACTION_SLACK', 'ACTION_GITHUB'],
  },
  advanced: {
    label: 'Advanced',
    types: [
      'CONTROL_PARALLEL',
      'CONTROL_JOIN',
      'CONTROL_LOOP',
      'ACTION_SET_VARIABLE',
      'ACTION_TRANSFORM',
      'ACTION_SUB_WORKFLOW',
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
