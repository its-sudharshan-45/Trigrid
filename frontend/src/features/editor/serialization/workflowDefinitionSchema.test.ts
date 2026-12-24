import { describe, expect, it } from 'vitest';
import { ZodError } from 'zod';
import { SAMPLE_WORKFLOW_DEFINITION } from '../../../test/workflowFixtures';
import type { WorkflowDefinition, WorkflowNode } from '../../../types/workflow';
import { DEFAULT_RETRY_POLICY, DEFAULT_WORKFLOW_SETTINGS } from '../constants/workflowDefaults';
import { parseWorkflowDefinition } from './workflowDefinitionSchema';

function definitionWithNode(node: unknown): unknown {
  return { schemaVersion: 1, nodes: [node], edges: [] };
}

function rawNode(
  type: string,
  config: unknown,
  overrides: Record<string, unknown> = {},
): Record<string, unknown> {
  return {
    id: 'node_1',
    type,
    position: { x: 0, y: 0 },
    data: { label: 'Node', config },
    ...overrides,
  };
}

const MALFORMED_DEFINITIONS: Array<[string, unknown]> = [
  ['null document', null],
  ['array document', []],
  ['plain text document', 'not-json'],
  ['missing schemaVersion', { nodes: [], edges: [] }],
  ['unsupported schemaVersion', { schemaVersion: 2, nodes: [], edges: [] }],
  ['string schemaVersion', { schemaVersion: '1', nodes: [], edges: [] }],
  ['non-array nodes', { schemaVersion: 1, nodes: 'not-an-array', edges: [] }],
  ['null nodes', { schemaVersion: 1, nodes: null, edges: [] }],
  ['non-array edges', { schemaVersion: 1, nodes: [], edges: {} }],
  ['non-object settings', { schemaVersion: 1, settings: 'default', nodes: [], edges: [] }],
  [
    'fractional timeoutSeconds',
    { schemaVersion: 1, settings: { timeoutSeconds: 1.5 }, nodes: [], edges: [] },
  ],
  [
    'string timeoutSeconds',
    { schemaVersion: 1, settings: { timeoutSeconds: '300' }, nodes: [], edges: [] },
  ],
  [
    'non-object retryPolicy',
    { schemaVersion: 1, settings: { retryPolicy: 'fast' }, nodes: [], edges: [] },
  ],
  [
    'fractional retry maxRetries',
    {
      schemaVersion: 1,
      settings: { retryPolicy: { maxRetries: 1.5 } },
      nodes: [],
      edges: [],
    },
  ],
  [
    'boolean retry multiplier',
    {
      schemaVersion: 1,
      settings: { retryPolicy: { multiplier: true } },
      nodes: [],
      edges: [],
    },
  ],
];

const MALFORMED_NODES: Array<[string, unknown]> = [
  [
    'missing id',
    {
      type: 'ACTION_LOG',
      position: { x: 0, y: 0 },
      data: { label: 'Log', config: { message: '' } },
    },
  ],
  ['numeric id', rawNode('ACTION_LOG', { message: '' }, { id: 7 })],
  ['unknown node type', rawNode('ACTION_UNKNOWN', {})],
  [
    'missing type',
    {
      id: 'node_1',
      position: { x: 0, y: 0 },
      data: { label: 'Log', config: { message: '' } },
    },
  ],
  [
    'missing position',
    {
      id: 'node_1',
      type: 'ACTION_LOG',
      data: { label: 'Log', config: { message: '' } },
    },
  ],
  ['non-numeric position', rawNode('ACTION_LOG', { message: '' }, { position: { x: '0', y: 0 } })],
  ['missing data', { id: 'node_1', type: 'ACTION_LOG', position: { x: 0, y: 0 } }],
  [
    'missing label',
    rawNode('ACTION_LOG', { message: '' }, { data: { config: { message: '' } } }),
  ],
  [
    'non-string label',
    rawNode('ACTION_LOG', { message: '' }, { data: { label: 7, config: { message: '' } } }),
  ],
  ['missing config', rawNode('ACTION_LOG', { message: '' }, { data: { label: 'Log' } })],
  ['null config', rawNode('ACTION_LOG', null)],
  ['array config', rawNode('ACTION_LOG', [])],
  ['string config', rawNode('ACTION_LOG', 'config')],
  [
    'non-object retry',
    rawNode(
      'ACTION_LOG',
      { message: '' },
      { data: { label: 'Log', config: { message: '' }, retry: 'fast' } },
    ),
  ],
  [
    'fractional node retry',
    rawNode(
      'ACTION_LOG',
      { message: '' },
      {
        data: {
          label: 'Log',
          config: { message: '' },
          retry: { initialDelayMs: 1.5 },
        },
      },
    ),
  ],
];

const MALFORMED_CONFIGS: Array<[string, string, unknown]> = [
  ['TRIGGER_WEBHOOK with non-boolean requireSignature', 'TRIGGER_WEBHOOK', { requireSignature: 'yes' }],
  ['TRIGGER_SCHEDULE with non-string cron', 'TRIGGER_SCHEDULE', { cron: 5 }],
  ['TRIGGER_SCHEDULE with non-string timezone', 'TRIGGER_SCHEDULE', { timezone: 5 }],
  ['TRIGGER_SCHEDULE with fractional interval', 'TRIGGER_SCHEDULE', { intervalSeconds: 60.5 }],
  ['TRIGGER_APP_EVENT without eventName', 'TRIGGER_APP_EVENT', {}],
  ['TRIGGER_APP_EVENT with non-string eventName', 'TRIGGER_APP_EVENT', { eventName: 1 }],
  ['CONDITION with invalid logic', 'CONDITION', { logic: 'XOR', rules: [] }],
  ['CONDITION with non-array rules', 'CONDITION', { logic: 'AND', rules: 'rule' }],
  [
    'CONDITION rule missing left',
    'CONDITION',
    { logic: 'AND', rules: [{ operator: 'EQUALS', right: 1 }] },
  ],
  [
    'CONDITION rule with invalid operator',
    'CONDITION',
    { logic: 'AND', rules: [{ left: 'x', operator: 'MATCHES', right: 'y' }] },
  ],
  [
    'CONDITION rule with object right',
    'CONDITION',
    { logic: 'AND', rules: [{ left: 'x', operator: 'EQUALS', right: { nested: true } }] },
  ],
  [
    'CONDITION rule with null right',
    'CONDITION',
    { logic: 'AND', rules: [{ left: 'x', operator: 'EQUALS', right: null }] },
  ],
  [
    'ACTION_SEND_EMAIL missing body',
    'ACTION_SEND_EMAIL',
    { integrationId: 'i', to: 'a', subject: 's' },
  ],
  [
    'ACTION_SEND_EMAIL with non-string cc',
    'ACTION_SEND_EMAIL',
    { integrationId: 'i', to: 'a', subject: 's', body: 'b', cc: 1 },
  ],
  [
    'ACTION_HTTP_REQUEST with invalid method',
    'ACTION_HTTP_REQUEST',
    { method: 'CONNECT', url: 'https://example.com' },
  ],
  ['ACTION_HTTP_REQUEST with non-string url', 'ACTION_HTTP_REQUEST', { method: 'GET', url: 10 }],
  [
    'ACTION_HTTP_REQUEST with non-string header value',
    'ACTION_HTTP_REQUEST',
    { method: 'GET', url: 'https://example.com', headers: { 'X-Test': 1 } },
  ],
  [
    'ACTION_HTTP_REQUEST with non-string query value',
    'ACTION_HTTP_REQUEST',
    { method: 'GET', url: 'https://example.com', query: { page: 2 } },
  ],
  [
    'ACTION_HTTP_REQUEST with fractional timeoutMs',
    'ACTION_HTTP_REQUEST',
    { method: 'GET', url: 'https://example.com', timeoutMs: 100.5 },
  ],
  [
    'ACTION_DATABASE with invalid operation',
    'ACTION_DATABASE',
    { operation: 'DROP', collection: 'users', key: '1' },
  ],
  [
    'ACTION_DATABASE with non-object fields',
    'ACTION_DATABASE',
    { operation: 'UPSERT', collection: 'users', key: '1', fields: 'name' },
  ],
  ['ACTION_NOTIFICATION missing message', 'ACTION_NOTIFICATION', { title: 'Hello' }],
  ['ACTION_DELAY with fractional duration', 'ACTION_DELAY', { durationSeconds: 1.5 }],
  ['ACTION_DELAY with string duration', 'ACTION_DELAY', { durationSeconds: '60' }],
  ['ACTION_LOG with invalid level', 'ACTION_LOG', { message: 'hello', level: 'TRACE' }],
];

const MALFORMED_EDGES: Array<[string, unknown]> = [
  ['missing id', { source: 'a', target: 'b' }],
  ['missing source', { id: 'e1', target: 'b' }],
  ['missing target', { id: 'e1', source: 'a' }],
  ['numeric source', { id: 'e1', source: 1, target: 'b' }],
  ['unsupported sourceHandle', { id: 'e1', source: 'a', target: 'b', sourceHandle: 'left' }],
  ['non-string sourceHandle', { id: 'e1', source: 'a', target: 'b', sourceHandle: true }],
  ['null sourceHandle', { id: 'e1', source: 'a', target: 'b', sourceHandle: null }],
];

describe('workflowDefinitionSchema', () => {
  it('parses a complete typed definition without losing data', () => {
    const parsed: WorkflowDefinition = parseWorkflowDefinition(SAMPLE_WORKFLOW_DEFINITION);

    expect(parsed).toEqual(SAMPLE_WORKFLOW_DEFINITION);
    expect(parsed.nodes).toHaveLength(11);
    expect(parsed.edges).toHaveLength(3);
  });

  it('normalizes omitted settings, partial retry policies, and missing collections', () => {
    const minimal = parseWorkflowDefinition({ schemaVersion: 1 });
    expect(minimal).toEqual({
      schemaVersion: 1,
      settings: DEFAULT_WORKFLOW_SETTINGS,
      nodes: [],
      edges: [],
    });
    expect(minimal.settings).not.toBe(DEFAULT_WORKFLOW_SETTINGS);
    expect(minimal.settings.retryPolicy).not.toBe(DEFAULT_RETRY_POLICY);

    const nullSettings = parseWorkflowDefinition({
      schemaVersion: 1,
      settings: null,
      nodes: [],
      edges: [],
    });
    expect(nullSettings.settings).toEqual(DEFAULT_WORKFLOW_SETTINGS);

    const explicitZeroSettings = parseWorkflowDefinition({
      schemaVersion: 1,
      settings: {
        timeoutSeconds: 0,
        retryPolicy: {
          maxRetries: 0,
          initialDelayMs: null,
          multiplier: 1.25,
          maxDelayMs: null,
          jitter: 0,
        },
      },
    });
    expect(explicitZeroSettings.settings).toEqual({
      timeoutSeconds: 0,
      retryPolicy: {
        maxRetries: 0,
        initialDelayMs: DEFAULT_RETRY_POLICY.initialDelayMs,
        multiplier: 1.25,
        maxDelayMs: DEFAULT_RETRY_POLICY.maxDelayMs,
        jitter: 0,
      },
    });

    const partialNodeRetry = parseWorkflowDefinition({
      schemaVersion: 1,
      nodes: [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          position: { x: 0, y: 0 },
          data: {
            label: 'Log',
            config: { message: 'hi' },
            retry: { maxRetries: 4 },
          },
        },
      ],
    });
    expect(partialNodeRetry.nodes[0]).toEqual({
      id: 'log_1',
      type: 'ACTION_LOG',
      position: { x: 0, y: 0 },
      data: {
        label: 'Log',
        config: { message: 'hi' },
        retry: { maxRetries: 4 },
      },
    });
  });

  it('strips unknown structural fields while preserving arbitrary node config fields', () => {
    const parsed = parseWorkflowDefinition({
      schemaVersion: 1,
      futureTopLevelFlag: true,
      settings: {
        timeoutSeconds: 45,
        futureSettingsFlag: 'ignored',
        retryPolicy: { maxRetries: 1, futureRetryFlag: true },
      },
      nodes: [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          futureNodeFlag: 'ignored',
          position: { x: 10, y: 20, futurePositionFlag: 1 },
          data: {
            label: 'Audit log',
            futureDataFlag: 123,
            config: {
              message: 'hello',
              level: 'DEBUG',
              futureConfigOption: 42,
              nested: { keep: ['me'] },
            },
            retry: { maxRetries: 2, futureRetryOption: 'ignored' },
          },
        },
        {
          id: 'webhook_1',
          type: 'TRIGGER_WEBHOOK',
          position: { x: 0, y: 0 },
          data: {
            label: 'Webhook',
            config: { requireSignature: false, dedupeIdenticalBodiesSeconds: 60 },
          },
        },
        {
          id: 'condition_1',
          type: 'CONDITION',
          position: { x: 300, y: 0 },
          data: {
            label: 'Condition',
            config: {
              logic: 'OR',
              rules: [
                {
                  left: '{{trigger.body.age}}',
                  operator: 'GREATER_THAN',
                  right: 18,
                  futureRuleOption: true,
                },
                { left: '{{trigger.body.name}}', operator: 'IS_EMPTY' },
              ],
              futureConditionOption: 'ignored',
            },
          },
        },
      ],
      edges: [
        {
          id: 'edge_1',
          source: 'webhook_1',
          target: 'condition_1',
          futureEdgeFlag: 'ignored',
        },
      ],
    });

    expect(parsed).toEqual({
      schemaVersion: 1,
      settings: {
        timeoutSeconds: 45,
        retryPolicy: {
          maxRetries: 1,
          initialDelayMs: DEFAULT_RETRY_POLICY.initialDelayMs,
          multiplier: DEFAULT_RETRY_POLICY.multiplier,
          maxDelayMs: DEFAULT_RETRY_POLICY.maxDelayMs,
          jitter: DEFAULT_RETRY_POLICY.jitter,
        },
      },
      nodes: [
        {
          id: 'log_1',
          type: 'ACTION_LOG',
          position: { x: 10, y: 20 },
          data: {
            label: 'Audit log',
            config: {
              message: 'hello',
              level: 'DEBUG',
              futureConfigOption: 42,
              nested: { keep: ['me'] },
            },
            retry: { maxRetries: 2 },
          },
        },
        {
          id: 'webhook_1',
          type: 'TRIGGER_WEBHOOK',
          position: { x: 0, y: 0 },
          data: {
            label: 'Webhook',
            config: { requireSignature: false, dedupeIdenticalBodiesSeconds: 60 },
          },
        },
        {
          id: 'condition_1',
          type: 'CONDITION',
          position: { x: 300, y: 0 },
          data: {
            label: 'Condition',
            config: {
              logic: 'OR',
              rules: [
                {
                  left: '{{trigger.body.age}}',
                  operator: 'GREATER_THAN',
                  right: 18,
                  futureRuleOption: true,
                },
                { left: '{{trigger.body.name}}', operator: 'IS_EMPTY' },
              ],
              futureConditionOption: 'ignored',
            },
          },
        },
      ],
      edges: [{ id: 'edge_1', source: 'webhook_1', target: 'condition_1' }],
    });

    expect(parsed).not.toHaveProperty('futureTopLevelFlag');
    expect(parsed.settings).not.toHaveProperty('futureSettingsFlag');
    expect(parsed.settings.retryPolicy).not.toHaveProperty('futureRetryFlag');
    expect(parsed.nodes[0]).not.toHaveProperty('futureNodeFlag');
    expect(parsed.nodes[0]?.position).not.toHaveProperty('futurePositionFlag');
    expect(parsed.nodes[0]?.data).not.toHaveProperty('futureDataFlag');
    expect(parsed.edges[0]).not.toHaveProperty('futureEdgeFlag');
  });

  it('accepts editor default configs for every node type', () => {
    const nodes: WorkflowNode[] = [
      {
        id: 'webhook_1',
        type: 'TRIGGER_WEBHOOK',
        position: { x: 0, y: 0 },
        data: { label: 'Webhook', config: {} },
      },
      {
        id: 'manual_1',
        type: 'TRIGGER_MANUAL',
        position: { x: 0, y: 0 },
        data: { label: 'Manual', config: {} },
      },
      {
        id: 'schedule_1',
        type: 'TRIGGER_SCHEDULE',
        position: { x: 0, y: 0 },
        data: {
          label: 'Schedule',
          config: { intervalSeconds: 300, timezone: 'UTC' },
        },
      },
      {
        id: 'app_event_1',
        type: 'TRIGGER_APP_EVENT',
        position: { x: 0, y: 0 },
        data: { label: 'Event', config: { eventName: 'USER_REGISTERED' } },
      },
      {
        id: 'condition_1',
        type: 'CONDITION',
        position: { x: 0, y: 0 },
        data: {
          label: 'Condition',
          config: {
            logic: 'AND',
            rules: [{ left: '', operator: 'EQUALS', right: '' }],
          },
        },
      },
      {
        id: 'email_1',
        type: 'ACTION_SEND_EMAIL',
        position: { x: 0, y: 0 },
        data: {
          label: 'Email',
          config: { integrationId: '', to: '', subject: '', body: '' },
        },
      },
      {
        id: 'http_1',
        type: 'ACTION_HTTP_REQUEST',
        position: { x: 0, y: 0 },
        data: { label: 'HTTP', config: { method: 'GET', url: '' } },
      },
      {
        id: 'database_1',
        type: 'ACTION_DATABASE',
        position: { x: 0, y: 0 },
        data: {
          label: 'Database',
          config: { operation: 'READ', collection: '', key: '' },
        },
      },
      {
        id: 'notification_1',
        type: 'ACTION_NOTIFICATION',
        position: { x: 0, y: 0 },
        data: { label: 'Notification', config: { title: '', message: '' } },
      },
      {
        id: 'delay_1',
        type: 'ACTION_DELAY',
        position: { x: 0, y: 0 },
        data: { label: 'Delay', config: { durationSeconds: 60 } },
      },
      {
        id: 'log_1',
        type: 'ACTION_LOG',
        position: { x: 0, y: 0 },
        data: { label: 'Log', config: { message: '', level: 'INFO' } },
      },
    ];

    expect(parseWorkflowDefinition({ schemaVersion: 1, nodes, edges: [] }).nodes).toEqual(nodes);
  });

  it.each([
    ['empty webhook config', 'TRIGGER_WEBHOOK', {}],
    ['cron schedule without timezone', 'TRIGGER_SCHEDULE', { cron: '0 0 9 * * *' }],
    ['interval schedule without timezone', 'TRIGGER_SCHEDULE', { intervalSeconds: 60 }],
    [
      'email without cc',
      'ACTION_SEND_EMAIL',
      { integrationId: 'i', to: 't', subject: 's', body: 'b' },
    ],
    [
      'HTTP request without optional fields',
      'ACTION_HTTP_REQUEST',
      { method: 'DELETE', url: 'https://example.com' },
    ],
    [
      'database action without fields',
      'ACTION_DATABASE',
      { operation: 'DELETE', collection: 'users', key: '1' },
    ],
    ['log without level', 'ACTION_LOG', { message: 'done' }],
  ] as Array<[string, string, unknown]>)('accepts optional config fields omitted for %s', (_label, type, config) => {
    expect(() =>
      parseWorkflowDefinition(definitionWithNode(rawNode(type, config))),
    ).not.toThrow();
  });

  it.each([
    ['EQUALS with string', { left: 'name', operator: 'EQUALS', right: 'Ada' }],
    ['NOT_EQUALS with number', { left: 'age', operator: 'NOT_EQUALS', right: 18 }],
    ['GREATER_THAN with number', { left: 'age', operator: 'GREATER_THAN', right: 18 }],
    ['LESS_THAN with number', { left: 'age', operator: 'LESS_THAN', right: 65 }],
    ['CONTAINS with string', { left: 'email', operator: 'CONTAINS', right: '@' }],
    ['IS_EMPTY without right', { left: 'name', operator: 'IS_EMPTY' }],
    ['IS_NOT_EMPTY without right', { left: 'name', operator: 'IS_NOT_EMPTY' }],
    ['EQUALS with boolean', { left: 'vip', operator: 'EQUALS', right: false }],
  ] as Array<[string, unknown]>)('accepts condition rule %s', (_label, rule) => {
    const parsed = parseWorkflowDefinition(
      definitionWithNode(rawNode('CONDITION', { logic: 'AND', rules: [rule] })),
    );
    expect(parsed.nodes[0]?.data.config).toEqual({ logic: 'AND', rules: [rule] });
  });

  it.each(MALFORMED_DEFINITIONS)('rejects malformed definition (%s)', (_label, value) => {
    expect(() => parseWorkflowDefinition(value)).toThrow(ZodError);
  });

  it.each(MALFORMED_NODES)('rejects malformed node (%s)', (_label, node) => {
    expect(() => parseWorkflowDefinition(definitionWithNode(node))).toThrow(ZodError);
  });

  it.each(MALFORMED_CONFIGS)('rejects malformed config (%s)', (_label, type, config) => {
    expect(() =>
      parseWorkflowDefinition(definitionWithNode(rawNode(type, config))),
    ).toThrow(ZodError);
  });

  it.each(MALFORMED_EDGES)('rejects malformed edge (%s)', (_label, edge) => {
    expect(() =>
      parseWorkflowDefinition({ schemaVersion: 1, nodes: [], edges: [edge] }),
    ).toThrow(ZodError);
  });
});
