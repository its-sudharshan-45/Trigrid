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
]);

const paginationSchema = z.object({
  page: z.number().int().nonnegative(),
  size: z.number().int().positive(),
  totalElements: z.number().int().nonnegative(),
  totalPages: z.number().int().nonnegative(),
});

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
});

const executionDetailSchema = executionSummarySchema.extend({
  triggerPayload: z.unknown().optional(),
  errorMessage: z.string().optional(),
  retryOfExecutionId: z.string().uuid().optional(),
  steps: z.array(executionStepSchema),
});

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
