import { useEditorStore } from '../../../../stores/editorStore';
import type { EditorNode } from '../../types/editorNode';
import {
  JoinConfigForm,
  LoopConfigForm,
  ParallelConfigForm,
  SetVariableConfigForm,
  SubWorkflowConfigForm,
  TransformConfigForm,
} from './AdvancedConfigForms';
import { ConditionConfigForm } from './ConditionConfigForm';
import {
  GitHubConfigForm,
  GoogleSheetsConfigForm,
  SlackConfigForm,
} from './ConnectorConfigForms';
import { DatabaseConfigForm } from './DatabaseConfigForm';
import { EmailConfigForm } from './EmailConfigForm';
import { HttpConfigForm } from './HttpConfigForm';
import { OutboundWebhookConfigForm } from './OutboundWebhookConfigForm';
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
    case 'ACTION_OUTBOUND_WEBHOOK':
      return (
        <OutboundWebhookConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_OUTBOUND_WEBHOOK', config)}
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
    case 'CONTROL_PARALLEL':
      return (
        <ParallelConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'CONTROL_PARALLEL', config)}
        />
      );
    case 'CONTROL_JOIN':
      return <JoinConfigForm />;
    case 'CONTROL_LOOP':
      return (
        <LoopConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'CONTROL_LOOP', config)}
        />
      );
    case 'ACTION_SET_VARIABLE':
      return (
        <SetVariableConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_SET_VARIABLE', config)}
        />
      );
    case 'ACTION_TRANSFORM':
      return (
        <TransformConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_TRANSFORM', config)}
        />
      );
    case 'ACTION_SUB_WORKFLOW':
      return (
        <SubWorkflowConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_SUB_WORKFLOW', config)}
        />
      );
    case 'ACTION_GOOGLE_SHEETS':
      return (
        <GoogleSheetsConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_GOOGLE_SHEETS', config)}
        />
      );
    case 'ACTION_SLACK':
      return (
        <SlackConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_SLACK', config)}
        />
      );
    case 'ACTION_GITHUB':
      return (
        <GitHubConfigForm
          config={data.config}
          onChange={(config) => updateNodeConfig(node.id, 'ACTION_GITHUB', config)}
        />
      );
  }
}
