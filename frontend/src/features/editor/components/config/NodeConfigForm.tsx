import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import { ConditionConfigForm } from './ConditionConfigForm';
import { DatabaseConfigForm } from './DatabaseConfigForm';
import { EmailConfigForm } from './EmailConfigForm';
import { HttpConfigForm } from './HttpConfigForm';
import {
  DelayConfigForm,
  LogConfigForm,
  NotificationConfigForm,
} from './SimpleActionConfigForms';
import {
  AppEventConfigForm,
  ManualConfigForm,
  ScheduleConfigForm,
  WebhookConfigForm,
} from './TriggerConfigForms';

type NodeConfigFormProps = {
  node: EditorNode;
};

export function NodeConfigForm({ node }: NodeConfigFormProps) {
  const updateNodeConfig = useEditorStore((state) => state.updateNodeConfig);
  const data = node.data;

  switch (data.nodeType) {
    case 'TRIGGER_WEBHOOK':
      return (
        <WebhookConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'TRIGGER_WEBHOOK', config)}
        />
      );
    case 'TRIGGER_MANUAL':
      return <ManualConfigForm />;
    case 'TRIGGER_SCHEDULE':
      return (
        <ScheduleConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'TRIGGER_SCHEDULE', config)}
        />
      );
    case 'TRIGGER_APP_EVENT':
      return (
        <AppEventConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'TRIGGER_APP_EVENT', config)}
        />
      );
    case 'CONDITION':
      return (
        <ConditionConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'CONDITION', config)}
        />
      );
    case 'ACTION_SEND_EMAIL':
      return (
        <EmailConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_SEND_EMAIL', config)}
        />
      );
    case 'ACTION_HTTP_REQUEST':
      return (
        <HttpConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_HTTP_REQUEST', config)}
        />
      );
    case 'ACTION_DATABASE':
      return (
        <DatabaseConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_DATABASE', config)}
        />
      );
    case 'ACTION_NOTIFICATION':
      return (
        <NotificationConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_NOTIFICATION', config)}
        />
      );
    case 'ACTION_DELAY':
      return (
        <DelayConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_DELAY', config)}
        />
      );
    case 'ACTION_LOG':
      return (
        <LogConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_LOG', config)}
        />
      );
  }
}
