import { z } from 'zod';
import type { RetryPolicy, WorkflowDefinition } from '../../../types/workflow';
import {
  DEFAULT_RETRY_POLICY,
  DEFAULT_WORKFLOW_SETTINGS,
} from '../constants/workflowDefaults';

const integerSchema = z.number().int();

const retryPolicyShape = {
  maxRetries: integerSchema,
  initialDelayMs: integerSchema,
  multiplier: z.number(),
  maxDelayMs: integerSchema,
  jitter: z.number(),
};

export const retryPolicySchema = z.object(retryPolicyShape);

const partialRetryPolicySchema = retryPolicySchema.partial();

/**
 * Workflow-level retry policies can be saved partially by the API (nullable DTO
 * fields are omitted when null). Missing or null values inherit engine defaults.
 */
const workflowRetryPolicySchema = z
  .object({
    maxRetries: integerSchema.nullish(),
    initialDelayMs: integerSchema.nullish(),
    multiplier: z.number().nullish(),
    maxDelayMs: integerSchema.nullish(),
    jitter: z.number().nullish(),
  })
  .nullish()
  .transform(
    (policy): RetryPolicy => ({
      maxRetries: policy?.maxRetries ?? DEFAULT_RETRY_POLICY.maxRetries,
      initialDelayMs: policy?.initialDelayMs ?? DEFAULT_RETRY_POLICY.initialDelayMs,
      multiplier: policy?.multiplier ?? DEFAULT_RETRY_POLICY.multiplier,
      maxDelayMs: policy?.maxDelayMs ?? DEFAULT_RETRY_POLICY.maxDelayMs,
      jitter: policy?.jitter ?? DEFAULT_RETRY_POLICY.jitter,
    }),
  );

/**
 * Defines the defaults for omitted settings so definitions without `settings`
 * (a valid backend response shape) still deserialize to the typed union.
 */
export const workflowSettingsSchema = z.preprocess(
  (value) => (value === null || value === undefined ? {} : value),
  z.object({
    timeoutSeconds: integerSchema
      .nullish()
      .transform((value) => value ?? DEFAULT_WORKFLOW_SETTINGS.timeoutSeconds),
    retryPolicy: workflowRetryPolicySchema,
    variables: z.record(z.string(), z.unknown()).optional(),
  }),
);

// Node configs use passthrough so fields preserved by the backend JsonNode that
// the editor does not manage yet (for example dedupeIdenticalBodiesSeconds) survive
// a load/save round trip.
const webhookConfigSchema = z
  .object({
    requireSignature: z.boolean().optional(),
    dedupeIdenticalBodiesSeconds: integerSchema.optional(),
  })
  .passthrough();

const manualConfigSchema = z.object({});

const scheduleConfigSchema = z
  .object({
    cron: z.string().optional(),
    intervalSeconds: integerSchema.optional(),
    timezone: z.string().optional(),
  })
  .passthrough();

const appEventConfigSchema = z
  .object({
    eventName: z.string(),
  })
  .passthrough();

const conditionRuleSchema = z
  .object({
    left: z.string(),
    operator: z.enum([
      'EQUALS',
      'NOT_EQUALS',
      'GREATER_THAN',
      'LESS_THAN',
      'CONTAINS',
      'IS_EMPTY',
      'IS_NOT_EMPTY',
    ]),
    right: z.union([z.string(), z.number(), z.boolean()]).optional(),
  })
  .passthrough();

const conditionConfigSchema = z
  .object({
    logic: z.enum(['AND', 'OR']),
    rules: z.array(conditionRuleSchema),
  })
  .passthrough();

const emailConfigSchema = z
  .object({
    integrationId: z.string(),
    to: z.string(),
    subject: z.string(),
    body: z.string(),
    cc: z.string().optional(),
  })
  .passthrough();

const httpConfigSchema = z
  .object({
    method: z.enum(['GET', 'POST', 'PUT', 'PATCH', 'DELETE']),
    url: z.string(),
    headers: z.record(z.string(), z.string()).optional(),
    query: z.record(z.string(), z.string()).optional(),
    body: z.unknown().optional(),
    integrationId: z.string().optional(),
    timeoutMs: integerSchema.optional(),
  })
  .passthrough();

const outboundWebhookConfigSchema = z
  .object({
    method: z.enum(['POST', 'PUT', 'PATCH', 'DELETE']),
    url: z.string(),
    headers: z.record(z.string(), z.string()).optional(),
    query: z.record(z.string(), z.string()).optional(),
    body: z.unknown().optional(),
    integrationId: z.string().optional(),
    timeoutMs: integerSchema.optional(),
  })
  .passthrough();

const databaseConfigSchema = z
  .object({
    operation: z.enum(['READ', 'UPSERT', 'DELETE']),
    collection: z.string(),
    key: z.string(),
    fields: z.record(z.string(), z.unknown()).optional(),
  })
  .passthrough();

const notificationConfigSchema = z
  .object({
    title: z.string(),
    message: z.string(),
  })
  .passthrough();

const delayConfigSchema = z
  .object({
    durationSeconds: integerSchema,
  })
  .passthrough();

const logConfigSchema = z
  .object({
    message: z.string(),
    level: z.enum(['DEBUG', 'INFO', 'WARN', 'ERROR']).optional(),
  })
  .passthrough();

const parallelConfigSchema = z
  .object({
    failurePolicy: z.enum(['COLLECT', 'FAIL_FAST']).optional(),
  })
  .passthrough();

const joinConfigSchema = z.object({});

const loopConfigSchema = z
  .object({
    source: z.string(),
    maxIterations: integerSchema.optional(),
  })
  .passthrough();

const assignmentValueSchema = z.union([z.string(), z.number(), z.boolean()]);

const setVariableConfigSchema = z
  .object({
    assignments: z.record(z.string(), assignmentValueSchema),
  })
  .passthrough();

const transformConfigSchema = z
  .object({
    assignments: z.record(z.string(), assignmentValueSchema).optional(),
    operations: z
      .array(
        z
          .object({
            op: z.enum(['UPPERCASE', 'LOWERCASE', 'TRIM']),
            source: z.string(),
            target: z.string(),
          })
          .passthrough(),
      )
      .optional(),
  })
  .passthrough();

const subWorkflowConfigSchema = z
  .object({
    workflowId: z.string(),
    input: z.record(z.string(), z.unknown()).optional(),
  })
  .passthrough();

const googleSheetsConfigSchema = z
  .object({
    operation: z.enum([
      'LIST_SPREADSHEETS',
      'READ_ROWS',
      'APPEND_ROWS',
      'UPDATE_ROWS',
      'CREATE_SPREADSHEET',
    ]),
    connectedAccountId: z.string(),
    spreadsheetId: z.string().optional(),
    range: z.string().optional(),
    title: z.string().optional(),
    values: z.unknown().optional(),
  })
  .passthrough();

const slackConfigSchema = z
  .object({
    operation: z.enum(['LIST_CHANNELS', 'SEND_MESSAGE', 'SEND_FORMATTED_MESSAGE']),
    connectedAccountId: z.string(),
    channel: z.string().optional(),
    text: z.string().optional(),
    threadTs: z.string().optional(),
    blocks: z.unknown().optional(),
  })
  .passthrough();

const githubConfigSchema = z
  .object({
    operation: z.enum([
      'LIST_REPOSITORIES',
      'LIST_ISSUES',
      'CREATE_ISSUE',
      'CREATE_ISSUE_COMMENT',
    ]),
    connectedAccountId: z.string(),
    repo: z.string().optional(),
    title: z.string().optional(),
    body: z.string().optional(),
    labels: z.string().optional(),
    issueNumber: z.union([integerSchema, z.string()]).optional(),
  })
  .passthrough();

const positionSchema = z.object({
  x: z.number(),
  y: z.number(),
});

function createNodeSchema<T extends string, C extends z.ZodTypeAny>(
  type: T,
  config: C,
) {
  return z.object({
    id: z.string(),
    type: z.literal(type),
    position: positionSchema,
    data: z.object({
      label: z.string(),
      config,
      retry: partialRetryPolicySchema.optional(),
    }),
  });
}

export const workflowNodeSchema = z.discriminatedUnion('type', [
  createNodeSchema('TRIGGER_WEBHOOK', webhookConfigSchema),
  createNodeSchema('TRIGGER_MANUAL', manualConfigSchema),
  createNodeSchema('TRIGGER_SCHEDULE', scheduleConfigSchema),
  createNodeSchema('TRIGGER_APP_EVENT', appEventConfigSchema),
  createNodeSchema('CONDITION', conditionConfigSchema),
  createNodeSchema('ACTION_SEND_EMAIL', emailConfigSchema),
  createNodeSchema('ACTION_HTTP_REQUEST', httpConfigSchema),
  createNodeSchema('ACTION_OUTBOUND_WEBHOOK', outboundWebhookConfigSchema),
  createNodeSchema('ACTION_DATABASE', databaseConfigSchema),
  createNodeSchema('ACTION_NOTIFICATION', notificationConfigSchema),
  createNodeSchema('ACTION_DELAY', delayConfigSchema),
  createNodeSchema('ACTION_LOG', logConfigSchema),
  createNodeSchema('CONTROL_PARALLEL', parallelConfigSchema),
  createNodeSchema('CONTROL_JOIN', joinConfigSchema),
  createNodeSchema('CONTROL_LOOP', loopConfigSchema),
  createNodeSchema('ACTION_SET_VARIABLE', setVariableConfigSchema),
  createNodeSchema('ACTION_TRANSFORM', transformConfigSchema),
  createNodeSchema('ACTION_SUB_WORKFLOW', subWorkflowConfigSchema),
  createNodeSchema('ACTION_GOOGLE_SHEETS', googleSheetsConfigSchema),
  createNodeSchema('ACTION_SLACK', slackConfigSchema),
  createNodeSchema('ACTION_GITHUB', githubConfigSchema),
]);

export const workflowEdgeSchema = z.object({
  id: z.string(),
  source: z.string(),
  target: z.string(),
  sourceHandle: z.enum(['true', 'false', 'body', 'done']).optional(),
});

/**
 * Runtime schema for workflow definitions loaded from the API or an AI draft.
 * Output is normalized to the typed WorkflowDefinition contract; the backend
 * WorkflowValidator remains the source of truth for semantic validation.
 */
export const workflowDefinitionSchema: z.ZodType<
  WorkflowDefinition,
  z.ZodTypeDef,
  unknown
> = z.object({
  schemaVersion: z.literal(1),
  settings: workflowSettingsSchema,
  nodes: z.array(workflowNodeSchema).default([]),
  edges: z.array(workflowEdgeSchema).default([]),
});

export function parseWorkflowDefinition(value: unknown): WorkflowDefinition {
  return workflowDefinitionSchema.parse(value);
}
