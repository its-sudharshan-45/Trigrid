import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useEditorStore } from '../../../stores/editorStore';
import { createEditorNodeData } from '../constants/nodeConfigDefaults';
import type { WorkflowNodeType } from '../constants/nodePalette';
import {
  parseWorkflowDefinition,
} from '../serialization/workflowDefinitionSchema';
import {
  deserializeWorkflowDefinition,
  serializeWorkflowDefinition,
} from '../serialization/workflowSerializer';
import type { EditorNode } from '../types/editorNode';
import { ConfigurationPanel } from './ConfigurationPanel';

function addNode(type: WorkflowNodeType, label: string): string {
  let nodeId: string | null = null;
  act(() => {
    nodeId = useEditorStore.getState().addNode({
      type,
      label,
      position: { x: 0, y: 0 },
    });
  });
  if (nodeId === null) {
    throw new Error(`Expected to add a "${type}" node.`);
  }
  return nodeId;
}

function selectNode(nodeId: string | null) {
  act(() => {
    useEditorStore.getState().selectNode(nodeId);
  });
}

function findNode(nodeId: string): EditorNode {
  const node = useEditorStore.getState().nodes.find((candidate) => candidate.id === nodeId);
  if (node === undefined) {
    throw new Error(`Expected node "${nodeId}" to exist.`);
  }
  return node;
}

type NodeFormCase = {
  type: WorkflowNodeType;
  label: string;
  sectionTitle: string;
  fields: { label: string; value?: string | number | null }[];
};

const NODE_FORM_CASES: NodeFormCase[] = [
  {
    type: 'TRIGGER_WEBHOOK',
    label: 'Webhook trigger',
    sectionTitle: 'Webhook settings',
    fields: [{ label: 'Require signature' }],
  },
  {
    type: 'TRIGGER_MANUAL',
    label: 'Manual trigger',
    sectionTitle: 'Manual settings',
    fields: [],
  },
  {
    type: 'TRIGGER_SCHEDULE',
    label: 'Schedule trigger',
    sectionTitle: 'Schedule settings',
    fields: [
      { label: 'Schedule mode', value: 'interval' },
      { label: 'Interval (seconds)', value: 300 },
      { label: 'Time zone', value: 'UTC' },
    ],
  },
  {
    type: 'TRIGGER_APP_EVENT',
    label: 'App event trigger',
    sectionTitle: 'App event settings',
    fields: [{ label: 'Event name', value: 'USER_REGISTERED' }],
  },
  {
    type: 'CONDITION',
    label: 'Condition',
    sectionTitle: 'Condition settings',
    fields: [
      { label: 'Logic', value: 'AND' },
      { label: 'Left value', value: '' },
      { label: 'Operator', value: 'EQUALS' },
      { label: 'Value type', value: 'string' },
      { label: 'Right value', value: '' },
    ],
  },
  {
    type: 'ACTION_SEND_EMAIL',
    label: 'Send email',
    sectionTitle: 'Email settings',
    fields: [
      { label: 'Integration ID', value: '' },
      { label: 'To', value: '' },
      { label: 'CC', value: '' },
      { label: 'Subject', value: '' },
      { label: 'Body', value: '' },
    ],
  },
  {
    type: 'ACTION_HTTP_REQUEST',
    label: 'HTTP request',
    sectionTitle: 'HTTP request settings',
    fields: [
      { label: 'Method', value: 'GET' },
      { label: 'URL', value: '' },
      { label: 'Integration ID', value: '' },
      { label: 'Timeout (ms)', value: null },
      { label: 'Body', value: '' },
    ],
  },
  {
    type: 'ACTION_DATABASE',
    label: 'Database',
    sectionTitle: 'Database settings',
    fields: [
      { label: 'Operation', value: 'READ' },
      { label: 'Collection', value: '' },
      { label: 'Key', value: '' },
    ],
  },
  {
    type: 'ACTION_NOTIFICATION',
    label: 'Notification',
    sectionTitle: 'Notification settings',
    fields: [
      { label: 'Title', value: '' },
      { label: 'Message', value: '' },
    ],
  },
  {
    type: 'ACTION_DELAY',
    label: 'Delay',
    sectionTitle: 'Delay settings',
    fields: [{ label: 'Duration (seconds)', value: 60 }],
  },
  {
    type: 'ACTION_LOG',
    label: 'Log',
    sectionTitle: 'Log settings',
    fields: [
      { label: 'Message', value: '' },
      { label: 'Level', value: 'INFO' },
    ],
  },
];

describe('ConfigurationPanel', () => {
  beforeEach(() => {
    useEditorStore.getState().resetGraph();
  });

  afterEach(() => {
    cleanup();
    useEditorStore.getState().resetGraph();
  });

  it('shows an empty state until a node is selected and follows selection changes', () => {
    render(<ConfigurationPanel />);
    const panel = screen.getByRole('complementary', { name: 'Node configuration' });
    expect(within(panel).getByText('Select a node to configure it.')).toBeInTheDocument();

    const webhookId = addNode('TRIGGER_WEBHOOK', 'Incoming webhook');
    const logId = addNode('ACTION_LOG', 'Audit log');

    selectNode(webhookId);
    expect(within(panel).queryByText('Select a node to configure it.')).not.toBeInTheDocument();
    expect(within(panel).getByLabelText('Label')).toHaveValue('Incoming webhook');
    expect(within(panel).getByLabelText('Require signature')).toBeInTheDocument();
    expect(within(panel).queryByLabelText('Message')).not.toBeInTheDocument();

    selectNode(logId);
    expect(within(panel).getByLabelText('Label')).toHaveValue('Audit log');
    expect(within(panel).getByLabelText('Message')).toHaveValue('');
    expect(within(panel).queryByLabelText('Require signature')).not.toBeInTheDocument();

    selectNode(null);
    expect(within(panel).getByText('Select a node to configure it.')).toBeInTheDocument();
  });

  it.each(NODE_FORM_CASES)(
    'renders the $type configuration form',
    (nodeCase: NodeFormCase) => {
      const nodeId = addNode(nodeCase.type, nodeCase.label);
      selectNode(nodeId);
      render(<ConfigurationPanel />);

      expect(screen.getByLabelText('Label')).toHaveValue(nodeCase.label);
      expect(screen.getByText(nodeCase.sectionTitle)).toBeInTheDocument();

      for (const field of nodeCase.fields) {
        const input = screen.getByLabelText(field.label);
        if (field.value !== undefined) {
          expect(input).toHaveValue(field.value);
        }
      }

      if (nodeCase.type === 'TRIGGER_MANUAL') {
        expect(
          screen.getByText(
            'This trigger has no additional settings. Run the workflow manually to start it.',
          ),
        ).toBeInTheDocument();
      }
    },
  );

  it('updates the selected node label in the store', () => {
    const nodeId = addNode('ACTION_LOG', 'Log');
    selectNode(nodeId);
    render(<ConfigurationPanel />);
    act(() => {
      useEditorStore.getState().markClean();
    });

    const labelInput = screen.getByLabelText('Label');
    fireEvent.change(labelInput, { target: { value: 'Audit log' } });

    expect(labelInput).toHaveValue('Audit log');
    expect(findNode(nodeId).data).toEqual({
      label: 'Audit log',
      nodeType: 'ACTION_LOG',
      config: { message: '', level: 'INFO' },
    });
    expect(useEditorStore.getState().isDirty).toBe(true);
  });

  it('updates webhook, manual, and app event trigger settings', () => {
    const nodes: EditorNode[] = [
      {
        id: 'webhook_1',
        type: 'TRIGGER_WEBHOOK',
        position: { x: 0, y: 0 },
        data: createEditorNodeData('TRIGGER_WEBHOOK', 'Webhook'),
      },
      {
        id: 'manual_1',
        type: 'TRIGGER_MANUAL',
        position: { x: 0, y: 100 },
        data: createEditorNodeData('TRIGGER_MANUAL', 'Manual'),
      },
      {
        id: 'app_event_1',
        type: 'TRIGGER_APP_EVENT',
        position: { x: 0, y: 200 },
        data: createEditorNodeData('TRIGGER_APP_EVENT', 'App event'),
      },
    ];
    act(() => {
      useEditorStore.getState().setGraph(nodes, []);
    });
    const webhookId = 'webhook_1';
    const manualId = 'manual_1';
    const appEventId = 'app_event_1';
    render(<ConfigurationPanel />);

    selectNode(webhookId);
    const signature = screen.getByLabelText('Require signature');
    expect(signature).not.toBeChecked();
    fireEvent.click(signature);
    expect(signature).toBeChecked();
    expect(findNode(webhookId).data.config).toEqual({ requireSignature: true });
    fireEvent.click(signature);
    expect(findNode(webhookId).data.config).toEqual({ requireSignature: false });

    selectNode(manualId);
    expect(
      screen.getByText(
        'This trigger has no additional settings. Run the workflow manually to start it.',
      ),
    ).toBeInTheDocument();

    selectNode(appEventId);
    const eventSelect = screen.getByLabelText('Event name');
    expect(eventSelect).toHaveValue('USER_REGISTERED');
    expect(
      within(eventSelect).getByRole('option', { name: 'User registered (USER_REGISTERED)' }),
    ).toBeInTheDocument();
  });

  it('updates schedule mode, cron expression, interval, and timezone', () => {
    const nodeId = addNode('TRIGGER_SCHEDULE', 'Schedule');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    const modeSelect = screen.getByLabelText('Schedule mode');
    expect(modeSelect).toHaveValue('interval');
    expect(screen.getByLabelText('Interval (seconds)')).toHaveValue(300);
    expect(screen.getByLabelText('Time zone')).toHaveValue('UTC');

    fireEvent.change(screen.getByLabelText('Time zone'), {
      target: { value: 'Asia/Kolkata' },
    });
    fireEvent.change(screen.getByLabelText('Interval (seconds)'), {
      target: { value: '900' },
    });
    expect(findNode(nodeId).data.config).toEqual({
      intervalSeconds: 900,
      timezone: 'Asia/Kolkata',
    });

    fireEvent.change(modeSelect, { target: { value: 'cron' } });
    expect(modeSelect).toHaveValue('cron');
    expect(screen.queryByLabelText('Interval (seconds)')).not.toBeInTheDocument();
    const cronInput = screen.getByLabelText('Cron expression');
    expect(cronInput).toHaveValue('0 0 9 * * *');
    expect(findNode(nodeId).data.config).toEqual({
      cron: '0 0 9 * * *',
      timezone: 'Asia/Kolkata',
    });
    expect('intervalSeconds' in findNode(nodeId).data.config).toBe(false);

    fireEvent.change(cronInput, { target: { value: '0 30 8 * * MON-FRI' } });
    expect(findNode(nodeId).data.config).toEqual({
      cron: '0 30 8 * * MON-FRI',
      timezone: 'Asia/Kolkata',
    });

    fireEvent.change(screen.getByLabelText('Time zone'), { target: { value: '' } });
    expect(findNode(nodeId).data.config).toEqual({ cron: '0 30 8 * * MON-FRI' });
    expect('timezone' in findNode(nodeId).data.config).toBe(false);

    fireEvent.change(modeSelect, { target: { value: 'interval' } });
    expect(screen.getByLabelText('Interval (seconds)')).toHaveValue(300);
    expect(findNode(nodeId).data.config).toEqual({ intervalSeconds: 300 });
    expect('cron' in findNode(nodeId).data.config).toBe(false);
  });

  it('edits condition logic and rules with type-aware right values', () => {
    const nodeId = addNode('CONDITION', 'Condition');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    const logicSelect = screen.getByLabelText('Logic');
    expect(logicSelect).toHaveValue('AND');
    expect(screen.getByRole('button', { name: 'Remove rule 1' })).toBeDisabled();

    fireEvent.change(logicSelect, { target: { value: 'OR' } });

    let ruleOne = screen.getByRole('group', { name: 'Rule 1' });
    fireEvent.change(within(ruleOne).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.age}}' },
    });
    fireEvent.change(within(ruleOne).getByLabelText('Right value'), {
      target: { value: '18' },
    });
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: '18' }],
    });

    fireEvent.change(within(ruleOne).getByLabelText('Value type'), {
      target: { value: 'number' },
    });
    expect(within(ruleOne).getByLabelText('Right value')).toHaveAttribute('type', 'number');
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: 0 }],
    });

    fireEvent.change(within(ruleOne).getByLabelText('Right value'), {
      target: { value: '21' },
    });
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: 21 }],
    });

    fireEvent.change(within(ruleOne).getByLabelText('Value type'), {
      target: { value: 'boolean' },
    });
    expect(within(ruleOne).getByLabelText('Right value')).toHaveValue('true');
    fireEvent.change(within(ruleOne).getByLabelText('Right value'), {
      target: { value: 'false' },
    });
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: false }],
    });

    fireEvent.change(within(ruleOne).getByLabelText('Operator'), {
      target: { value: 'IS_EMPTY' },
    });
    ruleOne = screen.getByRole('group', { name: 'Rule 1' });
    expect(within(ruleOne).queryByLabelText('Right value')).not.toBeInTheDocument();
    expect(within(ruleOne).queryByLabelText('Value type')).not.toBeInTheDocument();
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'IS_EMPTY' }],
    });

    fireEvent.change(within(ruleOne).getByLabelText('Operator'), {
      target: { value: 'EQUALS' },
    });
    ruleOne = screen.getByRole('group', { name: 'Rule 1' });
    expect(within(ruleOne).getByLabelText('Right value')).toHaveValue('');
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: '' }],
    });

    fireEvent.click(screen.getByRole('button', { name: 'Add rule' }));
    expect(screen.getByRole('group', { name: 'Rule 2' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Remove rule 1' })).toBeEnabled();
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [
        { left: '{{trigger.body.age}}', operator: 'EQUALS', right: '' },
        { left: '', operator: 'EQUALS', right: '' },
      ],
    });

    const ruleTwo = screen.getByRole('group', { name: 'Rule 2' });
    fireEvent.change(within(ruleTwo).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.plan}}' },
    });
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [
        { left: '{{trigger.body.age}}', operator: 'EQUALS', right: '' },
        { left: '{{trigger.body.plan}}', operator: 'EQUALS', right: '' },
      ],
    });

    fireEvent.click(screen.getByRole('button', { name: 'Remove rule 2' }));
    expect(screen.queryByRole('group', { name: 'Rule 2' })).not.toBeInTheDocument();
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'OR',
      rules: [{ left: '{{trigger.body.age}}', operator: 'EQUALS', right: '' }],
    });
    expect(screen.getByRole('button', { name: 'Remove rule 1' })).toBeDisabled();
  });

  it('keeps condition rule inputs aligned when an earlier rule is removed', () => {
    const nodeId = addNode('CONDITION', 'Condition');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    let ruleOne = screen.getByRole('group', { name: 'Rule 1' });
    fireEvent.change(within(ruleOne).getByLabelText('Value type'), {
      target: { value: 'number' },
    });
    fireEvent.change(within(ruleOne).getByLabelText('Right value'), {
      target: { value: '10' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Add rule' }));
    const ruleTwo = screen.getByRole('group', { name: 'Rule 2' });
    fireEvent.change(within(ruleTwo).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.total}}' },
    });
    fireEvent.change(within(ruleTwo).getByLabelText('Value type'), {
      target: { value: 'number' },
    });
    fireEvent.change(within(ruleTwo).getByLabelText('Right value'), {
      target: { value: '20' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Remove rule 1' }));
    ruleOne = screen.getByRole('group', { name: 'Rule 1' });
    expect(within(ruleOne).getByLabelText('Left value')).toHaveValue(
      '{{trigger.body.total}}',
    );
    expect(within(ruleOne).getByLabelText('Right value')).toHaveValue(20);
    expect(findNode(nodeId).data.config).toStrictEqual({
      logic: 'AND',
      rules: [{ left: '{{trigger.body.total}}', operator: 'EQUALS', right: 20 }],
    });
  });

  it('updates email settings and removes a cleared cc field', () => {
    const nodeId = addNode('ACTION_SEND_EMAIL', 'Send email');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    fireEvent.change(screen.getByLabelText('Integration ID'), {
      target: { value: '11111111-1111-4111-8111-111111111111' },
    });
    fireEvent.change(screen.getByLabelText('To'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(screen.getByLabelText('CC'), {
      target: { value: 'ops@example.com' },
    });
    fireEvent.change(screen.getByLabelText('Subject'), { target: { value: 'Welcome' } });
    fireEvent.change(screen.getByLabelText('Body'), {
      target: { value: 'Hello there' },
    });

    expect(findNode(nodeId).data.config).toEqual({
      integrationId: '11111111-1111-4111-8111-111111111111',
      to: '{{trigger.body.email}}',
      cc: 'ops@example.com',
      subject: 'Welcome',
      body: 'Hello there',
    });

    fireEvent.change(screen.getByLabelText('CC'), { target: { value: '' } });
    expect(findNode(nodeId).data.config).toStrictEqual({
      integrationId: '11111111-1111-4111-8111-111111111111',
      to: '{{trigger.body.email}}',
      subject: 'Welcome',
      body: 'Hello there',
    });
  });

  it('updates HTTP settings, key-value pairs, JSON body, and optional fields', () => {
    const nodeId = addNode('ACTION_HTTP_REQUEST', 'HTTP request');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    fireEvent.change(screen.getByLabelText('Method'), { target: { value: 'POST' } });
    fireEvent.change(screen.getByLabelText('URL'), {
      target: { value: 'https://api.example.com/users' },
    });
    fireEvent.change(screen.getByLabelText('Integration ID'), {
      target: { value: '22222222-2222-4222-8222-222222222222' },
    });
    fireEvent.change(screen.getByLabelText('Timeout (ms)'), {
      target: { value: '2500' },
    });

    expect(findNode(nodeId).data.config).toEqual({
      method: 'POST',
      url: 'https://api.example.com/users',
      integrationId: '22222222-2222-4222-8222-222222222222',
      timeoutMs: 2500,
    });

    act(() => {
      useEditorStore.getState().markClean();
    });
    fireEvent.click(screen.getByRole('button', { name: 'Add header' }));
    expect('headers' in findNode(nodeId).data.config).toBe(false);
    expect(useEditorStore.getState().isDirty).toBe(false);

    fireEvent.change(screen.getByLabelText('header 1 key'), {
      target: { value: 'Authorization' },
    });
    fireEvent.change(screen.getByLabelText('header 1 value'), {
      target: { value: 'Bearer token' },
    });
    expect(useEditorStore.getState().isDirty).toBe(true);
    expect(findNode(nodeId).data.config).toMatchObject({
      headers: { Authorization: 'Bearer token' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Add header' }));
    fireEvent.change(screen.getByLabelText('header 2 key'), {
      target: { value: 'X-Trace' },
    });
    fireEvent.change(screen.getByLabelText('header 2 value'), {
      target: { value: 'abc' },
    });
    expect(findNode(nodeId).data.config).toMatchObject({
      headers: { Authorization: 'Bearer token', 'X-Trace': 'abc' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Remove header 1' }));
    expect(findNode(nodeId).data.config).toMatchObject({
      headers: { 'X-Trace': 'abc' },
    });
    expect(screen.getByLabelText('header 1 value')).toHaveValue('abc');

    fireEvent.click(screen.getByRole('button', { name: 'Remove header 1' }));
    expect('headers' in findNode(nodeId).data.config).toBe(false);

    fireEvent.click(screen.getByRole('button', { name: 'Add parameter' }));
    fireEvent.change(screen.getByLabelText('query parameter 1 key'), {
      target: { value: 'limit' },
    });
    fireEvent.change(screen.getByLabelText('query parameter 1 value'), {
      target: { value: '10' },
    });
    expect(findNode(nodeId).data.config).toMatchObject({ query: { limit: '10' } });

    const bodyField = screen.getByLabelText('Body');
    fireEvent.change(bodyField, { target: { value: '{"name": "Ada"' } });
    expect(screen.getByText('Enter valid JSON.')).toBeInTheDocument();
    expect('body' in findNode(nodeId).data.config).toBe(false);

    fireEvent.change(bodyField, {
      target: { value: '{"name":"Ada","active":true}' },
    });
    expect(screen.queryByText('Enter valid JSON.')).not.toBeInTheDocument();
    expect(findNode(nodeId).data.config).toMatchObject({
      body: { name: 'Ada', active: true },
    });

    fireEvent.change(bodyField, { target: { value: '' } });
    expect('body' in findNode(nodeId).data.config).toBe(false);

    fireEvent.change(screen.getByLabelText('Timeout (ms)'), { target: { value: '' } });
    expect('timeoutMs' in findNode(nodeId).data.config).toBe(false);

    fireEvent.change(screen.getByLabelText('Integration ID'), {
      target: { value: '' },
    });
    expect('integrationId' in findNode(nodeId).data.config).toBe(false);
  });

  it('updates database settings and shows fields only for upsert', () => {
    const nodeId = addNode('ACTION_DATABASE', 'Database');
    selectNode(nodeId);
    render(<ConfigurationPanel />);

    expect(screen.queryByLabelText('Fields')).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Operation'), { target: { value: 'UPSERT' } });
    expect(screen.getByLabelText('Fields')).toHaveValue('{}');
    expect(findNode(nodeId).data.config).toStrictEqual({
      operation: 'UPSERT',
      collection: '',
      key: '',
      fields: {},
    });

    fireEvent.change(screen.getByLabelText('Collection'), {
      target: { value: 'customers' },
    });
    fireEvent.change(screen.getByLabelText('Key'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(screen.getByLabelText('Fields'), {
      target: { value: '{"status":"active","score":10}' },
    });
    expect(findNode(nodeId).data.config).toStrictEqual({
      operation: 'UPSERT',
      collection: 'customers',
      key: '{{trigger.body.email}}',
      fields: { status: 'active', score: 10 },
    });

    fireEvent.change(screen.getByLabelText('Fields'), { target: { value: '[]' } });
    expect(screen.getByText('Enter a JSON object.')).toBeInTheDocument();
    expect(findNode(nodeId).data.config).toMatchObject({
      fields: { status: 'active', score: 10 },
    });

    fireEvent.change(screen.getByLabelText('Operation'), { target: { value: 'DELETE' } });
    expect(screen.queryByLabelText('Fields')).not.toBeInTheDocument();
    expect(findNode(nodeId).data.config).toStrictEqual({
      operation: 'DELETE',
      collection: 'customers',
      key: '{{trigger.body.email}}',
    });
  });

  it('updates notification, delay, and log settings', () => {
    const notificationId = addNode('ACTION_NOTIFICATION', 'Notification');
    const delayId = addNode('ACTION_DELAY', 'Delay');
    const logId = addNode('ACTION_LOG', 'Log');
    render(<ConfigurationPanel />);

    selectNode(notificationId);
    fireEvent.change(screen.getByLabelText('Title'), { target: { value: 'New signup' } });
    fireEvent.change(screen.getByLabelText('Message'), {
      target: { value: 'Welcome {{trigger.body.name}}' },
    });
    expect(findNode(notificationId).data.config).toEqual({
      title: 'New signup',
      message: 'Welcome {{trigger.body.name}}',
    });

    selectNode(delayId);
    const durationInput = screen.getByLabelText('Duration (seconds)');
    expect(durationInput).toHaveValue(60);
    fireEvent.change(durationInput, { target: { value: '120' } });
    expect(findNode(delayId).data.config).toEqual({ durationSeconds: 120 });

    fireEvent.change(durationInput, { target: { value: '1.5' } });
    expect(screen.getByText('Enter a whole number.')).toBeInTheDocument();
    expect(findNode(delayId).data.config).toEqual({ durationSeconds: 120 });
    fireEvent.blur(durationInput);
    expect(durationInput).toHaveValue(120);
    expect(screen.queryByText('Enter a whole number.')).not.toBeInTheDocument();

    selectNode(logId);
    expect(screen.getByLabelText('Level')).toHaveValue('INFO');
    fireEvent.change(screen.getByLabelText('Message'), {
      target: { value: 'Log message' },
    });
    fireEvent.change(screen.getByLabelText('Level'), { target: { value: 'ERROR' } });
    expect(findNode(logId).data.config).toEqual({
      message: 'Log message',
      level: 'ERROR',
    });
  });

  it('resets local form drafts when switching selected nodes', () => {
    const firstId = addNode('ACTION_HTTP_REQUEST', 'First request');
    const secondId = addNode('ACTION_HTTP_REQUEST', 'Second request');
    selectNode(firstId);
    render(<ConfigurationPanel />);

    fireEvent.change(screen.getByLabelText('Body'), {
      target: { value: '{"invalid"' },
    });
    expect(screen.getByText('Enter valid JSON.')).toBeInTheDocument();

    selectNode(secondId);
    const secondBody = screen.getByLabelText('Body');
    expect(secondBody).toHaveValue('');
    expect(screen.queryByText('Enter valid JSON.')).not.toBeInTheDocument();

    fireEvent.change(secondBody, { target: { value: '{"ok":true}' } });
    expect(findNode(secondId).data.config).toMatchObject({ body: { ok: true } });

    selectNode(firstId);
    expect(screen.getByLabelText('Body')).toHaveValue('');
    expect('body' in findNode(firstId).data.config).toBe(false);
  });

  it('round-trips form-emitted configuration for every node type through the store and serializer', () => {
    const nodes: EditorNode[] = [
      {
        id: 'webhook_1',
        type: 'TRIGGER_WEBHOOK',
        position: { x: 0, y: 0 },
        data: createEditorNodeData('TRIGGER_WEBHOOK', 'Webhook trigger'),
      },
      {
        id: 'manual_1',
        type: 'TRIGGER_MANUAL',
        position: { x: 0, y: 100 },
        data: createEditorNodeData('TRIGGER_MANUAL', 'Manual trigger'),
      },
      {
        id: 'schedule_1',
        type: 'TRIGGER_SCHEDULE',
        position: { x: 0, y: 200 },
        data: createEditorNodeData('TRIGGER_SCHEDULE', 'Schedule trigger'),
      },
      {
        id: 'app_event_1',
        type: 'TRIGGER_APP_EVENT',
        position: { x: 0, y: 300 },
        data: createEditorNodeData('TRIGGER_APP_EVENT', 'App event trigger'),
      },
      {
        id: 'condition_1',
        type: 'CONDITION',
        position: { x: 260, y: 0 },
        data: createEditorNodeData('CONDITION', 'Condition'),
      },
      {
        id: 'email_1',
        type: 'ACTION_SEND_EMAIL',
        position: { x: 520, y: 0 },
        data: createEditorNodeData('ACTION_SEND_EMAIL', 'Send email'),
      },
      {
        id: 'http_1',
        type: 'ACTION_HTTP_REQUEST',
        position: { x: 520, y: 120 },
        data: createEditorNodeData('ACTION_HTTP_REQUEST', 'HTTP request'),
      },
      {
        id: 'database_1',
        type: 'ACTION_DATABASE',
        position: { x: 520, y: 240 },
        data: createEditorNodeData('ACTION_DATABASE', 'Database'),
      },
      {
        id: 'notification_1',
        type: 'ACTION_NOTIFICATION',
        position: { x: 520, y: 360 },
        data: createEditorNodeData('ACTION_NOTIFICATION', 'Notification'),
      },
      {
        id: 'delay_1',
        type: 'ACTION_DELAY',
        position: { x: 260, y: 240 },
        data: createEditorNodeData('ACTION_DELAY', 'Delay'),
      },
      {
        id: 'log_1',
        type: 'ACTION_LOG',
        position: { x: 780, y: 120 },
        data: createEditorNodeData('ACTION_LOG', 'Log'),
      },
    ];
    act(() => {
      useEditorStore.getState().setGraph(nodes, []);
    });
    render(<ConfigurationPanel />);

    selectNode('webhook_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'New customer webhook' },
    });
    fireEvent.click(screen.getByLabelText('Require signature'));

    selectNode('manual_1');
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: 'Manual run' } });

    selectNode('schedule_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'Nightly schedule' },
    });
    fireEvent.change(screen.getByLabelText('Schedule mode'), { target: { value: 'cron' } });
    fireEvent.change(screen.getByLabelText('Cron expression'), {
      target: { value: '0 30 2 * * *' },
    });
    fireEvent.change(screen.getByLabelText('Time zone'), {
      target: { value: 'Asia/Kolkata' },
    });

    selectNode('app_event_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'User registered' },
    });

    selectNode('condition_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'Eligible customer?' },
    });
    fireEvent.change(screen.getByLabelText('Logic'), { target: { value: 'OR' } });
    const firstRule = screen.getByRole('group', { name: 'Rule 1' });
    fireEvent.change(within(firstRule).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(within(firstRule).getByLabelText('Operator'), {
      target: { value: 'IS_NOT_EMPTY' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Add rule' }));
    const secondRule = screen.getByRole('group', { name: 'Rule 2' });
    fireEvent.change(within(secondRule).getByLabelText('Left value'), {
      target: { value: '{{trigger.body.age}}' },
    });
    fireEvent.change(within(secondRule).getByLabelText('Value type'), {
      target: { value: 'number' },
    });
    fireEvent.change(within(secondRule).getByLabelText('Right value'), {
      target: { value: '18' },
    });
    fireEvent.change(within(secondRule).getByLabelText('Operator'), {
      target: { value: 'GREATER_THAN' },
    });

    selectNode('email_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'Welcome email' },
    });
    fireEvent.change(screen.getByLabelText('Integration ID'), {
      target: { value: '11111111-1111-4111-8111-111111111111' },
    });
    fireEvent.change(screen.getByLabelText('To'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(screen.getByLabelText('CC'), {
      target: { value: 'ops@example.com' },
    });
    fireEvent.change(screen.getByLabelText('Subject'), {
      target: { value: 'Welcome to Trigrid' },
    });
    fireEvent.change(screen.getByLabelText('Body'), {
      target: { value: 'Hi {{trigger.body.name}}, welcome!' },
    });

    selectNode('http_1');
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: 'Notify CRM' } });
    fireEvent.change(screen.getByLabelText('Method'), { target: { value: 'POST' } });
    fireEvent.change(screen.getByLabelText('URL'), {
      target: { value: 'https://api.example.com/contacts' },
    });
    fireEvent.change(screen.getByLabelText('Integration ID'), {
      target: { value: '22222222-2222-4222-8222-222222222222' },
    });
    fireEvent.change(screen.getByLabelText('Timeout (ms)'), { target: { value: '5000' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add header' }));
    fireEvent.change(screen.getByLabelText('header 1 key'), {
      target: { value: 'Authorization' },
    });
    fireEvent.change(screen.getByLabelText('header 1 value'), {
      target: { value: 'Bearer token' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Add parameter' }));
    fireEvent.change(screen.getByLabelText('query parameter 1 key'), {
      target: { value: 'source' },
    });
    fireEvent.change(screen.getByLabelText('query parameter 1 value'), {
      target: { value: 'trigrid' },
    });
    fireEvent.change(screen.getByLabelText('Body'), {
      target: { value: '{"email":"{{trigger.body.email}}"}' },
    });

    selectNode('database_1');
    fireEvent.change(screen.getByLabelText('Label'), {
      target: { value: 'Save customer' },
    });
    fireEvent.change(screen.getByLabelText('Operation'), { target: { value: 'UPSERT' } });
    fireEvent.change(screen.getByLabelText('Collection'), { target: { value: 'customers' } });
    fireEvent.change(screen.getByLabelText('Key'), {
      target: { value: '{{trigger.body.email}}' },
    });
    fireEvent.change(screen.getByLabelText('Fields'), {
      target: { value: '{"active":true,"visits":1}' },
    });

    selectNode('notification_1');
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: 'Notify team' } });
    fireEvent.change(screen.getByLabelText('Title'), { target: { value: 'New customer' } });
    fireEvent.change(screen.getByLabelText('Message'), {
      target: { value: '{{trigger.body.name}} signed up' },
    });

    selectNode('delay_1');
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: 'Wait a minute' } });
    fireEvent.change(screen.getByLabelText('Duration (seconds)'), {
      target: { value: '90' },
    });

    selectNode('log_1');
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: 'Audit log' } });
    fireEvent.change(screen.getByLabelText('Message'), {
      target: { value: 'Workflow finished' },
    });
    fireEvent.change(screen.getByLabelText('Level'), { target: { value: 'WARN' } });

    const expectedLabels: Record<string, string> = {
      webhook_1: 'New customer webhook',
      manual_1: 'Manual run',
      schedule_1: 'Nightly schedule',
      app_event_1: 'User registered',
      condition_1: 'Eligible customer?',
      email_1: 'Welcome email',
      http_1: 'Notify CRM',
      database_1: 'Save customer',
      notification_1: 'Notify team',
      delay_1: 'Wait a minute',
      log_1: 'Audit log',
    };
    const expectedConfigs: Record<string, unknown> = {
      webhook_1: { requireSignature: true },
      manual_1: {},
      schedule_1: { cron: '0 30 2 * * *', timezone: 'Asia/Kolkata' },
      app_event_1: { eventName: 'USER_REGISTERED' },
      condition_1: {
        logic: 'OR',
        rules: [
          { left: '{{trigger.body.email}}', operator: 'IS_NOT_EMPTY' },
          { left: '{{trigger.body.age}}', operator: 'GREATER_THAN', right: 18 },
        ],
      },
      email_1: {
        integrationId: '11111111-1111-4111-8111-111111111111',
        to: '{{trigger.body.email}}',
        cc: 'ops@example.com',
        subject: 'Welcome to Trigrid',
        body: 'Hi {{trigger.body.name}}, welcome!',
      },
      http_1: {
        method: 'POST',
        url: 'https://api.example.com/contacts',
        headers: { Authorization: 'Bearer token' },
        query: { source: 'trigrid' },
        body: { email: '{{trigger.body.email}}' },
        integrationId: '22222222-2222-4222-8222-222222222222',
        timeoutMs: 5000,
      },
      database_1: {
        operation: 'UPSERT',
        collection: 'customers',
        key: '{{trigger.body.email}}',
        fields: { active: true, visits: 1 },
      },
      notification_1: {
        title: 'New customer',
        message: '{{trigger.body.name}} signed up',
      },
      delay_1: { durationSeconds: 90 },
      log_1: { message: 'Workflow finished', level: 'WARN' },
    };

    const beforeReload = useEditorStore.getState();
    expect(beforeReload.isDirty).toBe(true);
    for (const [nodeId, label] of Object.entries(expectedLabels)) {
      expect(findNode(nodeId).data.label).toBe(label);
    }
    for (const [nodeId, expectedConfig] of Object.entries(expectedConfigs)) {
      expect(findNode(nodeId).data.config).toStrictEqual(expectedConfig);
    }

    const definition = serializeWorkflowDefinition({
      nodes: beforeReload.nodes,
      edges: beforeReload.edges,
      settings: beforeReload.settings,
    });
    expect(parseWorkflowDefinition(definition)).toEqual(definition);
    const reloaded = deserializeWorkflowDefinition(definition);

    act(() => {
      useEditorStore.getState().resetGraph();
      useEditorStore.getState().setGraph(reloaded.nodes, reloaded.edges, reloaded.settings);
    });
    const afterReload = useEditorStore.getState();
    expect(afterReload.isDirty).toBe(false);
    for (const [nodeId, label] of Object.entries(expectedLabels)) {
      expect(findNode(nodeId).data.label).toBe(label);
    }
    for (const [nodeId, expectedConfig] of Object.entries(expectedConfigs)) {
      expect(findNode(nodeId).data.config).toStrictEqual(expectedConfig);
    }
    expect(
      serializeWorkflowDefinition({
        nodes: afterReload.nodes,
        edges: afterReload.edges,
        settings: afterReload.settings,
      }),
    ).toEqual(definition);

    selectNode('condition_1');
    expect(screen.getByLabelText('Logic')).toHaveValue('OR');
    const reloadedRuleOne = screen.getByRole('group', { name: 'Rule 1' });
    expect(within(reloadedRuleOne).getByLabelText('Left value')).toHaveValue(
      '{{trigger.body.email}}',
    );
    expect(within(reloadedRuleOne).queryByLabelText('Right value')).not.toBeInTheDocument();
    const reloadedRuleTwo = screen.getByRole('group', { name: 'Rule 2' });
    expect(within(reloadedRuleTwo).getByLabelText('Right value')).toHaveValue(18);

    selectNode('http_1');
    expect(screen.getByLabelText('Method')).toHaveValue('POST');
    expect(screen.getByLabelText('URL')).toHaveValue('https://api.example.com/contacts');
    expect(screen.getByLabelText('Timeout (ms)')).toHaveValue(5000);
    expect(screen.getByLabelText('header 1 key')).toHaveValue('Authorization');
    expect(screen.getByLabelText('Body')).toHaveValue(
      '{\n  "email": "{{trigger.body.email}}"\n}',
    );
  });
});
