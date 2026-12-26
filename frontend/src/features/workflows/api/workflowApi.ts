import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';
import type { components } from '../../../types/api/schema';
import type { WorkflowDefinition } from '../../../types/workflow';
import { workflowDefinitionSchema } from '../../editor/serialization/workflowDefinitionSchema';

export const workflowStatusSchema = z.enum(['DRAFT', 'ACTIVE', 'INACTIVE']);
export const workflowTriggerTypeSchema = z.enum(['WEBHOOK', 'MANUAL', 'SCHEDULE', 'APP_EVENT']);

const workflowSummarySchema = z.object({
  id: z.string().uuid(),
  name: z.string().min(1),
  description: z.string().optional(),
  status: workflowStatusSchema,
  triggerType: workflowTriggerTypeSchema.optional(),
  latestVersion: z.number().int().positive(),
  lastExecutionStatus: z.string().optional(),
  updatedAt: z.string().min(1),
});

const paginationSchema = z.object({
  page: z.number().int().nonnegative(),
  size: z.number().int().positive(),
  totalElements: z.number().int().nonnegative(),
  totalPages: z.number().int().nonnegative(),
});

const listResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(workflowSummarySchema),
  pagination: paginationSchema,
});

const webhookInfoSchema = z.object({
  url: z.string().min(1),
  tokenShownOnce: z.boolean(),
});

const createResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    id: z.string().uuid(),
    name: z.string().min(1),
    status: workflowStatusSchema,
    latestVersion: z.number().int().positive(),
    webhook: webhookInfoSchema.optional(),
    createdAt: z.string().min(1),
  }),
});

const workflowTriggerInfoSchema = z.object({
  type: workflowTriggerTypeSchema,
  enabled: z.boolean(),
});

const workflowDetailSchema = z.object({
  id: z.string().uuid(),
  name: z.string().min(1),
  description: z.string().optional(),
  status: workflowStatusSchema,
  latestVersion: z.number().int().positive(),
  activeVersion: z.number().int().positive().optional(),
  definition: workflowDefinitionSchema,
  trigger: workflowTriggerInfoSchema.optional(),
  createdAt: z.string().min(1),
  updatedAt: z.string().min(1),
});

const workflowDetailResponseSchema = z.object({
  success: z.literal(true),
  data: workflowDetailSchema,
});

const updateResponseSchema = z.object({
  success: z.literal(true),
  data: workflowSummarySchema,
});

const workflowStatusResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    id: z.string().uuid(),
    status: workflowStatusSchema,
    activeVersion: z.number().int().positive().nullish(),
    webhookSecret: z.string().nullish(),
  }),
});

export type WorkflowStatus = z.infer<typeof workflowStatusSchema>;
export type WorkflowTriggerType = z.infer<typeof workflowTriggerTypeSchema>;
export type WorkflowSummary = z.infer<typeof workflowSummarySchema>;
export type WorkflowPagination = z.infer<typeof paginationSchema>;
export type CreatedWorkflow = z.infer<typeof createResponseSchema>['data'];
export type WorkflowDetail = z.infer<typeof workflowDetailSchema>;
export type WorkflowStatusResult = z.infer<typeof workflowStatusResponseSchema>['data'];

export type ListWorkflowsParams = {
  page?: number;
  size?: number;
  status?: WorkflowStatus;
  q?: string;
  sort?: string;
};

export type WorkflowListResult = {
  items: WorkflowSummary[];
  pagination: WorkflowPagination;
};

export type CreateWorkflowInput = {
  name: string;
  description?: string;
  definition: unknown;
};

export type UpdateWorkflowInput = {
  name: string;
  description?: string;
  changeNote?: string;
  baseVersion: number;
  definition: WorkflowDefinition;
};

export async function listWorkflows(
  params: ListWorkflowsParams = {},
): Promise<WorkflowListResult> {
  const response = await apiClient.get<
    components['schemas']['ApiResponseListWorkflowSummaryResponse']
  >('/workflows', { params });
  const parsed = listResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

export async function createWorkflow(input: CreateWorkflowInput): Promise<CreatedWorkflow> {
  const response = await apiClient.post<
    components['schemas']['ApiResponseWorkflowCreatedResponse']
  >('/workflows', input);
  return createResponseSchema.parse(response.data).data;
}

export async function getWorkflow(workflowId: string): Promise<WorkflowDetail> {
  const response = await apiClient.get<components['schemas']['ApiResponseWorkflowResponse']>(
    `/workflows/${encodeURIComponent(workflowId)}`,
  );
  return workflowDetailResponseSchema.parse(response.data).data;
}

export async function updateWorkflow(
  workflowId: string,
  input: UpdateWorkflowInput,
): Promise<WorkflowSummary> {
  const response = await apiClient.put<
    components['schemas']['ApiResponseWorkflowSummaryResponse']
  >(`/workflows/${encodeURIComponent(workflowId)}`, input);
  return updateResponseSchema.parse(response.data).data;
}

export async function activateWorkflow(
  workflowId: string,
  version?: number,
): Promise<WorkflowStatusResult> {
  const body: components['schemas']['ActivateWorkflowRequest'] =
    version === undefined ? {} : { version };
  const response = await apiClient.post<
    components['schemas']['ApiResponseWorkflowStatusResponse']
  >(`/workflows/${encodeURIComponent(workflowId)}/activate`, body);
  return workflowStatusResponseSchema.parse(response.data).data;
}

const rotateWebhookTokenResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    url: z.string().min(1),
    tokenShownOnce: z.boolean(),
  }),
});

const rotateWebhookSecretResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    secret: z.string().min(1),
    tokenShownOnce: z.boolean(),
  }),
});

export type RotateWebhookTokenResult = z.infer<
  typeof rotateWebhookTokenResponseSchema
>['data'];
export type RotateWebhookSecretResult = z.infer<
  typeof rotateWebhookSecretResponseSchema
>['data'];

/** Phase 7: rotate the webhook URL token; the new URL is shown exactly once. */
export async function rotateWebhookToken(
  workflowId: string,
): Promise<RotateWebhookTokenResult> {
  const response = await apiClient.post<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}/webhook-token/rotate`,
  );
  return rotateWebhookTokenResponseSchema.parse(response.data).data;
}

/** Phase 7: rotate the webhook HMAC signing secret; shown exactly once. */
export async function rotateWebhookSecret(
  workflowId: string,
): Promise<RotateWebhookSecretResult> {
  const response = await apiClient.post<unknown>(
    `/workflows/${encodeURIComponent(workflowId)}/webhook-secret/rotate`,
  );
  return rotateWebhookSecretResponseSchema.parse(response.data).data;
}

export async function deactivateWorkflow(workflowId: string): Promise<WorkflowStatusResult> {
  const response = await apiClient.post<
    components['schemas']['ApiResponseWorkflowStatusResponse']
  >(`/workflows/${encodeURIComponent(workflowId)}/deactivate`);
  return workflowStatusResponseSchema.parse(response.data).data;
}
