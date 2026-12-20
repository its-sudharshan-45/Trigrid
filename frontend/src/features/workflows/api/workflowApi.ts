import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';
import type { components } from '../../../types/api/schema';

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

export type WorkflowStatus = z.infer<typeof workflowStatusSchema>;
export type WorkflowTriggerType = z.infer<typeof workflowTriggerTypeSchema>;
export type WorkflowSummary = z.infer<typeof workflowSummarySchema>;
export type WorkflowPagination = z.infer<typeof paginationSchema>;
export type CreatedWorkflow = z.infer<typeof createResponseSchema>['data'];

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
