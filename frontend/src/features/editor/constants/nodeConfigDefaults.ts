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
  ACTION_DATABASE: () => ({ operation: 'READ', collection: '', key: '' }),
  ACTION_NOTIFICATION: () => ({ title: '', message: '' }),
  ACTION_DELAY: () => ({ durationSeconds: 60 }),
  ACTION_LOG: () => ({ message: '', level: 'INFO' }),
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
    case 'ACTION_DATABASE':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_NOTIFICATION':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_DELAY':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
    case 'ACTION_LOG':
      return { label, nodeType: type, config: createDefaultNodeConfig(type) };
  }
}
