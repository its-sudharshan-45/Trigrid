import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';

export const integrationTypeSchema = z.enum(['SMTP', 'HTTP_API']);
export const integrationStatusSchema = z.enum(['ACTIVE', 'ERROR', 'DISABLED']);

const integrationSchema = z.object({
  id: z.string().uuid(),
  name: z.string().min(1),
  type: integrationTypeSchema,
  config: z.unknown(),
  hasSecret: z.boolean(),
  status: integrationStatusSchema,
  lastTestedAt: z.string().optional(),
  createdAt: z.string().min(1),
  updatedAt: z.string().min(1),
});

const integrationResponseSchema = z.object({
  success: z.literal(true),
  data: integrationSchema,
});

const integrationListResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(integrationSchema),
});

export type IntegrationType = z.infer<typeof integrationTypeSchema>;
export type IntegrationStatus = z.infer<typeof integrationStatusSchema>;
export type Integration = z.infer<typeof integrationSchema>;

export type IntegrationInput = {
  name: string;
  type: IntegrationType;
  config: Record<string, unknown>;
  secret?: string;
};

export async function listIntegrations(): Promise<Integration[]> {
  const response = await apiClient.get<unknown>('/integrations');
  return integrationListResponseSchema.parse(response.data).data;
}

export async function getIntegration(integrationId: string): Promise<Integration> {
  const response = await apiClient.get<unknown>(
    `/integrations/${encodeURIComponent(integrationId)}`,
  );
  return integrationResponseSchema.parse(response.data).data;
}

export async function createIntegration(input: IntegrationInput): Promise<Integration> {
  const response = await apiClient.post<unknown>('/integrations', input);
  return integrationResponseSchema.parse(response.data).data;
}

export async function updateIntegration(
  integrationId: string,
  input: IntegrationInput,
): Promise<Integration> {
  const response = await apiClient.put<unknown>(
    `/integrations/${encodeURIComponent(integrationId)}`,
    input,
  );
  return integrationResponseSchema.parse(response.data).data;
}

export async function deleteIntegration(integrationId: string): Promise<void> {
  await apiClient.delete(`/integrations/${encodeURIComponent(integrationId)}`);
}

const providerFieldSchema = z.object({
  name: z.string(),
  label: z.string(),
  kind: z.string(),
  required: z.boolean(),
  hint: z.string(),
});

const providerSchema = z.object({
  type: integrationTypeSchema,
  displayName: z.string(),
  description: z.string(),
  authTypes: z.array(z.string()),
  requiresSecret: z.boolean(),
  fields: z.array(providerFieldSchema),
});

export type IntegrationProvider = z.infer<typeof providerSchema>;
export type IntegrationProviderField = z.infer<typeof providerFieldSchema>;

const providerListResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(providerSchema),
});

export async function listIntegrationProviders(): Promise<IntegrationProvider[]> {
  const response = await apiClient.get<unknown>('/integrations/providers');
  return providerListResponseSchema.parse(response.data).data;
}

const integrationTestResultSchema = z.object({
  integrationId: z.string().uuid(),
  ok: z.boolean(),
  statusCode: z.number().nullable().optional(),
  latencyMs: z.number().nullable().optional(),
  errorCode: z.string().nullable().optional(),
  testedAt: z.string().optional(),
});

export type IntegrationTestResult = z.infer<typeof integrationTestResultSchema>;

const integrationTestResponseSchema = z.object({
  success: z.literal(true),
  data: integrationTestResultSchema,
});

export async function testIntegration(integrationId: string): Promise<IntegrationTestResult> {
  const response = await apiClient.post<unknown>(
    `/integrations/${encodeURIComponent(integrationId)}/test`,
  );
  return integrationTestResponseSchema.parse(response.data).data;
}

export async function activateIntegration(integrationId: string): Promise<Integration> {
  const response = await apiClient.post<unknown>(
    `/integrations/${encodeURIComponent(integrationId)}/activate`,
  );
  return integrationResponseSchema.parse(response.data).data;
}

export async function deactivateIntegration(integrationId: string): Promise<Integration> {
  const response = await apiClient.post<unknown>(
    `/integrations/${encodeURIComponent(integrationId)}/deactivate`,
  );
  return integrationResponseSchema.parse(response.data).data;
}

const integrationRequestSchema = z.object({
  id: z.string().uuid(),
  direction: z.string(),
  kind: z.string(),
  workflowId: z.string().uuid().nullable().optional(),
  executionId: z.string().uuid().nullable().optional(),
  nodeId: z.string().nullable().optional(),
  integrationId: z.string().uuid().nullable().optional(),
  method: z.string().nullable().optional(),
  url: z.string().nullable().optional(),
  statusCode: z.number().nullable().optional(),
  success: z.boolean(),
  duplicate: z.boolean(),
  errorCode: z.string().nullable().optional(),
  errorMessage: z.string().nullable().optional(),
  responseBodySnippet: z.string().nullable().optional(),
  durationMs: z.number().nullable().optional(),
  attempt: z.number().optional(),
  headers: z.unknown().optional(),
  createdAt: z.string().optional(),
});

export type IntegrationRequest = z.infer<typeof integrationRequestSchema>;

const integrationRequestListResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(integrationRequestSchema),
});

export async function listIntegrationRequests(params?: {
  direction?: string;
  workflowId?: string;
  executionId?: string;
  page?: number;
  size?: number;
}): Promise<IntegrationRequest[]> {
  const response = await apiClient.get<unknown>('/integration-requests', { params });
  return integrationRequestListResponseSchema.parse(response.data).data;
}
