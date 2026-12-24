import type { WorkflowDefinition } from '../types/workflow';

/**
 * Small valid definition used by API and editor tests that do not need every
 * node type: a manual trigger connected to a log action with custom settings.
 */
export const SIMPLE_WORKFLOW_DEFINITION: WorkflowDefinition = {
  schemaVersion: 1,
  settings: {
    timeoutSeconds: 120,
    retryPolicy: {
      maxRetries: 2,
      initialDelayMs: 1000,
      multiplier: 1.5,
      maxDelayMs: 30000,
      jitter: 0.2,
    },
  },
  nodes: [
    {
      id: 'trigger_manual_1',
      type: 'TRIGGER_MANUAL',
      position: { x: 40, y: 80 },
      data: {
        label: 'Manual trigger',
        config: {},
      },
    },
    {
      id: 'action_log_1',
      type: 'ACTION_LOG',
      position: { x: 320, y: 80 },
      data: {
        label: 'Log',
        config: { message: 'Workflow started', level: 'INFO' },
      },
    },
  ],
  edges: [{ id: 'edge_1', source: 'trigger_manual_1', target: 'action_log_1' }],
};

/**
 * Complete definition fixture covering all 11 node types, populated optional
 * configuration fields, partial node retry overrides, and both condition handles.
 */
export const SAMPLE_WORKFLOW_DEFINITION: WorkflowDefinition = {
  schemaVersion: 1,
  settings: {
    timeoutSeconds: 120,
    retryPolicy: {
      maxRetries: 2,
      initialDelayMs: 1000,
      multiplier: 1.5,
      maxDelayMs: 30000,
      jitter: 0.2,
    },
  },
  nodes: [
    {
      id: 'webhook_1',
      type: 'TRIGGER_WEBHOOK',
      position: { x: 0, y: 0 },
      data: {
        label: 'Incoming webhook',
        config: { requireSignature: true },
        retry: { maxRetries: 1 },
      },
    },
    {
      id: 'manual_1',
      type: 'TRIGGER_MANUAL',
      position: { x: 0, y: 120 },
      data: {
        label: 'Manual run',
        config: {},
      },
    },
    {
      id: 'schedule_1',
      type: 'TRIGGER_SCHEDULE',
      position: { x: 0, y: 240 },
      data: {
        label: 'Nightly schedule',
        config: { cron: '0 0 2 * * *', timezone: 'UTC' },
      },
    },
    {
      id: 'app_event_1',
      type: 'TRIGGER_APP_EVENT',
      position: { x: 0, y: 360 },
      data: {
        label: 'User registered',
        config: { eventName: 'USER_REGISTERED' },
      },
    },
    {
      id: 'condition_1',
      type: 'CONDITION',
      position: { x: 280, y: 0 },
      data: {
        label: 'Eligible customer?',
        config: {
          logic: 'AND',
          rules: [
            { left: '{{trigger.body.email}}', operator: 'IS_NOT_EMPTY' },
            {
              left: '{{trigger.body.age}}',
              operator: 'GREATER_THAN',
              right: 18,
            },
            { left: '{{trigger.body.vip}}', operator: 'EQUALS', right: false },
          ],
        },
      },
    },
    {
      id: 'email_1',
      type: 'ACTION_SEND_EMAIL',
      position: { x: 560, y: -40 },
      data: {
        label: 'Welcome email',
        config: {
          integrationId: '33333333-3333-4333-8333-333333333333',
          to: '{{trigger.body.email}}',
          subject: 'Welcome',
          body: 'Hello {{trigger.body.name}}',
          cc: 'ops@example.com',
        },
      },
    },
    {
      id: 'http_1',
      type: 'ACTION_HTTP_REQUEST',
      position: { x: 560, y: 120 },
      data: {
        label: 'Notify CRM',
        config: {
          method: 'POST',
          url: 'https://crm.example.com/contacts',
          headers: { Authorization: 'Bearer token' },
          query: { source: 'trigrid' },
          body: { email: '{{trigger.body.email}}' },
          timeoutMs: 5000,
        },
      },
    },
    {
      id: 'database_1',
      type: 'ACTION_DATABASE',
      position: { x: 560, y: 280 },
      data: {
        label: 'Save customer',
        config: {
          operation: 'UPSERT',
          collection: 'customers',
          key: '{{trigger.body.email}}',
          fields: { active: true, visits: 1 },
        },
      },
    },
    {
      id: 'notification_1',
      type: 'ACTION_NOTIFICATION',
      position: { x: 560, y: 440 },
      data: {
        label: 'Notify team',
        config: {
          title: 'New customer',
          message: '{{trigger.body.name}} signed up',
        },
      },
    },
    {
      id: 'delay_1',
      type: 'ACTION_DELAY',
      position: { x: 280, y: 240 },
      data: {
        label: 'Wait a minute',
        config: { durationSeconds: 60 },
      },
    },
    {
      id: 'log_1',
      type: 'ACTION_LOG',
      position: { x: 840, y: 120 },
      data: {
        label: 'Audit log',
        config: { message: 'Workflow finished', level: 'INFO' },
      },
    },
  ],
  edges: [
    {
      id: 'edge_webhook_condition',
      source: 'webhook_1',
      target: 'condition_1',
    },
    {
      id: 'edge_condition_true',
      source: 'condition_1',
      target: 'email_1',
      sourceHandle: 'true',
    },
    {
      id: 'edge_condition_false',
      source: 'condition_1',
      target: 'log_1',
      sourceHandle: 'false',
    },
  ],
};
