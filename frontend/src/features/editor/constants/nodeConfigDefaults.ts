import type { WorkflowNodeType } from './nodePalette';
import type { EditorNodeData, NodeConfigFor } from '../types/editorNode';

type NodeConfigFactoryMap = {
  [T in WorkflowNodeType]: () => NodeConfigFor<T>;
};

const NODE_CONFIG_FACTORIES: NodeConfigFactoryMap = {
  TRIGGER_WEBHOOK: () => ({}),
  TRIGGER_MANUAL: () => ({}),
  TRIGGER_SCHEDULE: () => ({ intervalSeconds: 300, timezone: 'UTC' }),
  TRIGGER_APP_EVENT: () => ({ eventName: 'USER_REGISTERED' }),
  CONDITION: () => ({
    logic: 'AND',
    rules: [{ left: '', operator: 'EQUALS', right: '' }],
  }),
  ACTION_SEND_EMAIL: () => ({
    integrationId: '',
    to: '',
    subject: '',
    body: '',
  }),
  ACTION_HTTP_REQUEST: () => ({ method: 'GET', url: '' }),
  ACTION_OUTBOUND_WEBHOOK: () => ({ method: 'POST', url: '' }),
  ACTION_DATABASE: () => ({ operation: 'READ', collection: '', key: '' }),
  ACTION_NOTIFICATION: () => ({ title: '', message: '' }),
  ACTION_DELAY: () => ({ durationSeconds: 60 }),
  ACTION_LOG: () => ({ message: '', level: 'INFO' }),
  CONTROL_PARALLEL: () => ({ failurePolicy: 'COLLECT' }),
  CONTROL_JOIN: () => ({}),
  CONTROL_LOOP: () => ({ source: '{{trigger.body.items}}', maxIterations: 100 }),
  ACTION_SET_VARIABLE: () => ({ assignments: { value: '' } }),
  ACTION_TRANSFORM: () => ({ assignments: { value: '' } }),
  ACTION_SUB_WORKFLOW: () => ({ workflowId: '', input: {} }),
  ACTION_GOOGLE_SHEETS: () => ({
    operation: 'READ_ROWS',
    connectedAccountId: '',
    spreadsheetId: '',
  }),
  ACTION_SLACK: () => ({
    operation: 'SEND_MESSAGE',
    connectedAccountId: '',
    channel: '',
    text: '',
  }),
  ACTION_GITHUB: () => ({ operation: 'LIST_REPOSITORIES', connectedAccountId: '' }),
};

export function createDefaultNodeConfig<T extends WorkflowNodeType>(
  type: T,
): NodeConfigFor<T> {
  return NODE_CONFIG_FACTORIES[type]();
}

export function createEditorNodeData(
  type: WorkflowNodeType,
  label: string,
): EditorNodeData {
  switch (type) {
    case 'TRIGGER_WEBHOOK':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'TRIGGER_MANUAL':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'TRIGGER_SCHEDULE':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'TRIGGER_APP_EVENT':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'CONDITION':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_SEND_EMAIL':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_HTTP_REQUEST':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_OUTBOUND_WEBHOOK':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_DATABASE':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_NOTIFICATION':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_DELAY':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_LOG':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'CONTROL_PARALLEL':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'CONTROL_JOIN':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'CONTROL_LOOP':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_SET_VARIABLE':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_TRANSFORM':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_SUB_WORKFLOW':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_GOOGLE_SHEETS':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_SLACK':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_GITHUB':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
  }
}
