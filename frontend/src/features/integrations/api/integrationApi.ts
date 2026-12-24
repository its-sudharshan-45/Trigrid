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
