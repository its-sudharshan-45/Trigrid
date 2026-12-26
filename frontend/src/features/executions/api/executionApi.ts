import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';

export const executionStatusSchema = z.enum([
  'PENDING',
  'RUNNING',
  'RETRYING',
  'SUCCESS',
  'FAILED',
  'CANCELLED',
]);

export const executionTriggerTypeSchema = z.enum([
  'WEBHOOK',
  'MANUAL',
  'SCHEDULE',
  'APP_EVENT',
  'RETRY',
  'SUB_WORKFLOW',
]);

const paginationSchema = z.object({
  page: z.number().int().nonnegative(),
  size: z.number().int().positive(),
  totalElements: z.number().int().nonnegative(),
  totalPages: z.number().int().nonnegative(),
});

export const failureKindSchema = z.enum(['RETRYABLE', 'NON_RETRYABLE', 'TIMEOUT', 'CANCELLED', 'UNKNOWN']);
export type FailureKind = z.infer<typeof failureKindSchema>;

const executionSummarySchema = z.object({
  id: z.string().uuid(),
  workflowId: z.string().uuid(),
  workflowName: z.string().optional(),
  workflowVersion: z.number().int().positive().optional(),
  status: executionStatusSchema,
  triggerType: executionTriggerTypeSchema,
  failedNodeId: z.string().optional(),
  errorCode: z.string().optional(),
  startedAt: z.string().optional(),
  finishedAt: z.string().optional(),
  durationMs: z.number().optional(),
  createdAt: z.string().min(1),
  currentAttempt: z.number().int().nonnegative().optional(),
  maxAttempts: z.number().int().nonnegative().optional(),
  nextRetryAt: z.string().optional(),
  failureKind: failureKindSchema.optional(),
  retryOfExecutionId: z.string().uuid().optional(),
  parentExecutionId: z.string().uuid().optional(),
  parentNodeId: z.string().optional(),
  depth: z.number().int().nonnegative().optional(),
});

const executionStepSchema = z.object({
  nodeId: z.string(),
  nodeType: z.string(),
  nodeName: z.string().optional(),
  status: z.enum(['PENDING', 'RUNNING', 'WAITING', 'RETRYING', 'SUCCESS', 'FAILED', 'SKIPPED']),
  attempt: z.number().int().nonnegative(),
  input: z.unknown().optional(),
  output: z.unknown().optional(),
  errorCode: z.string().optional(),
  errorMessage: z.string().optional(),
  durationMs: z.number().optional(),
  startedAt: z.string().optional(),
  finishedAt: z.string().optional(),
  maxAttempts: z.number().int().nonnegative().optional(),
  resumeAt: z.string().optional(),
  failureKind: failureKindSchema.optional(),
  operationKey: z.string().optional(),
  outcomeUncertain: z.boolean().optional(),
  invocationKey: z.string().optional(),
  branchKey: z.string().optional(),
});

const executionDetailSchema = executionSummarySchema.extend({
  triggerPayload: z.unknown().optional(),
  errorMessage: z.string().optional(),
  retryOfExecutionId: z.string().uuid().optional(),
  steps: z.array(executionStepSchema),
  currentAttempt: z.number().int().nonnegative().optional(),
  maxAttempts: z.number().int().nonnegative().optional(),
  nextRetryAt: z.string().optional(),
  failureKind: failureKindSchema.optional(),
  cancelRequestedAt: z.string().optional(),
  recoveryCount: z.number().int().nonnegative().optional(),
  leaseExpiresAt: z.string().optional(),
  lockedBy: z.string().optional(),
});

export const executionAttemptSchema = z.object({
  id: z.string().uuid(),
  executionId: z.string().uuid(),
  attemptNo: z.number().int().nonnegative(),
  triggeredBy: z.string(),
  status: executionStatusSchema,
  errorCode: z.string().optional(),
  errorMessage: z.string().optional(),
  failureKind: failureKindSchema.optional(),
  nextRetryAt: z.string().optional(),
  startedAt: z.string().optional(),
  finishedAt: z.string().optional(),
  durationMs: z.number().optional(),
  createdAt: z.string().min(1),
});

export const stepAttemptSchema = z.object({
  id: z.string().uuid(),
  executionId: z.string().uuid(),
  stepId: z.string().uuid().optional(),
  nodeId: z.string(),
  attemptNo: z.number().int().nonnegative(),
  status: z.enum(['PENDING', 'RUNNING', 'WAITING', 'RETRYING', 'SUCCESS', 'FAILED', 'SKIPPED']),
  errorCode: z.string().optional(),
  errorMessage: z.string().optional(),
  failureKind: failureKindSchema.optional(),
  outcomeUncertain: z.boolean().optional(),
  startedAt: z.string().optional(),
  finishedAt: z.string().optional(),
  durationMs: z.number().optional(),
  createdAt: z.string().min(1),
});

export const reliabilityStatsSchema = z.object({
  totalExecutions: z.number(),
  pending: z.number(),
  running: z.number(),
  retrying: z.number(),
  succeeded: z.number(),
  failed: z.number(),
  cancelled: z.number(),
  successRate: z.number(),
  avgDurationMs: z.number().optional(),
  retryableFailures: z.number(),
  nonRetryableFailures: z.number(),
  timeoutFailures: z.number(),
  recoveredExecutions: z.number(),
  retriedExecutions: z.number(),
});

export type ExecutionAttempt = z.infer<typeof executionAttemptSchema>;
export type StepAttempt = z.infer<typeof stepAttemptSchema>;
export type ReliabilityStats = z.infer<typeof reliabilityStatsSchema>;

const executionLogSchema = z.object({
  id: z.number(),
  executionId: z.string().uuid(),
  stepId: z.string().uuid().optional(),
  stepNodeId: z.string().optional(),
  level: z.enum(['DEBUG', 'INFO', 'WARN', 'ERROR']),
  message: z.string(),
  metadata: z.unknown().optional(),
  createdAt: z.string().min(1),
});

const listResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(executionSummarySchema),
  pagination: paginationSchema,
});

const detailResponseSchema = z.object({
  success: z.literal(true),
  data: executionDetailSchema,
});

const logsResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(executionLogSchema),
  pagination: paginationSchema,
});

const runResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    executionId: z.string().uuid(),
    status: z.string().min(1),
    duplicate: z.boolean().optional(),
  }),
});

export type ExecutionStatus = z.infer<typeof executionStatusSchema>;
export type ExecutionTriggerType = z.infer<typeof executionTriggerTypeSchema>;
export type ExecutionSummary = z.infer<typeof executionSummarySchema>;
export type ExecutionStep = z.infer<typeof executionStepSchema>;
export type ExecutionDetail = z.infer<typeof executionDetailSchema>;
export type ExecutionLog = z.infer<typeof executionLogSchema>;
export type ExecutionPagination = z.infer<typeof paginationSchema>;
export type RunWorkflowResult = z.infer<typeof runResponseSchema>['data'];

export type ListExecutionsParams = {
  workflowId?: string;
  status?: ExecutionStatus;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
};

export type ExecutionListResult = {
  items: ExecutionSummary[];
  pagination: ExecutionPagination;
};

export type ExecutionLogsResult = {
  items: ExecutionLog[];
  pagination: ExecutionPagination;
};

export async function listExecutions(
  params: ListExecutionsParams = {},
): Promise<ExecutionListResult> {
  const response = await apiClient.get<unknown>('/executions', { params });
  const parsed = listResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

export async function listWorkflowExecutions(
  workflowId: string,
  params: Omit<ListExecutionsParams, 'workflowId'> = {},
): Promise<ExecutionListResult> {
  const response = await apiClient.get<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}/executions`,
    { params },
  );
  const parsed = listResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

export async function getExecution(executionId: string): Promise<ExecutionDetail> {
  const response = await apiClient.get<unknown>(
    `/executions/${encodeURIComponent(executionId)}`,
  );
  return detailResponseSchema.parse(response.data).data;
}

export async function listExecutionLogs(
  executionId: string,
  params: { level?: ExecutionLog['level']; page?: number; size?: number } = {},
): Promise<ExecutionLogsResult> {
  const response = await apiClient.get<unknown>(
    `/executions/${encodeURIComponent(executionId)}/logs`,
    { params },
  );
  const parsed = logsResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

const attemptsResponseSchema = z.object({ success: z.literal(true), data: z.array(executionAttemptSchema) });
const retriesResponseSchema = z.object({ success: z.literal(true), data: z.array(stepAttemptSchema) });
const reliabilityResponseSchema = z.object({ success: z.literal(true), data: reliabilityStatsSchema });
const cancelResponseSchema = z.object({ success: z.literal(true), data: z.object({ id: z.string().uuid(), status: executionStatusSchema }).passthrough() });
const retryResponseSchema = z.object({ success: z.literal(true), data: z.object({ executionId: z.string().uuid(), status: z.string(), duplicate: z.boolean().optional(), retryOfExecutionId: z.string().optional() }) });

export async function listExecutionAttempts(executionId: string): Promise<ExecutionAttempt[]> {
  const response = await apiClient.get<unknown>(`/executions/${encodeURIComponent(executionId)}/attempts`);
  return attemptsResponseSchema.parse(response.data).data;
}

export async function listExecutionRetries(executionId: string): Promise<StepAttempt[]> {
  const response = await apiClient.get<unknown>(`/executions/${encodeURIComponent(executionId)}/retries`);
  return retriesResponseSchema.parse(response.data).data;
}

export async function getReliabilityStats(): Promise<ReliabilityStats> {
  const response = await apiClient.get<unknown>('/executions/reliability');
  return reliabilityResponseSchema.parse(response.data).data;
}

export async function listFailedExecutions(params: { page?: number; size?: number } = {}): Promise<ExecutionListResult> {
  const response = await apiClient.get<unknown>('/executions/failed', { params });
  const parsed = listResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

export async function cancelExecution(executionId: string): Promise<void> {
  const response = await apiClient.post<unknown>(`/executions/${encodeURIComponent(executionId)}/cancel`);
  cancelResponseSchema.parse(response.data);
}

export async function retryExecution(executionId: string): Promise<RunWorkflowResult> {
  const response = await apiClient.post<unknown>(`/executions/${encodeURIComponent(executionId)}/retry`);
  const parsed = retryResponseSchema.parse(response.data).data;
  return { executionId: parsed.executionId, status: parsed.status, duplicate: parsed.duplicate };
}

export function formatDuration(durationMs?: number): string {
  if (durationMs === undefined || durationMs === null) return '—';
  if (durationMs < 1000) return `${durationMs} ms`;
  if (durationMs < 60000) return `${(durationMs / 1000).toFixed(1)} s`;
  return `${Math.floor(durationMs / 60000)}m ${Math.round((durationMs % 60000) / 1000)}s`;
}

export async function runWorkflow(
  workflowId: string,
  payload?: unknown,
): Promise<RunWorkflowResult> {
  const body: { payload?: unknown } = {};
  if (payload !== undefined) {
    body.payload = payload;
  }
  const response = await apiClient.post<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}/run`,
    body,
  );
  return runResponseSchema.parse(response.data).data;
}
