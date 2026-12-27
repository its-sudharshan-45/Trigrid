import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';

/** Phase 8: connector directory + connected-account API (tokens never returned). */

const fieldSchema = z.object({
  name: z.string(),
  label: z.string(),
  kind: z.string(),
  required: z.boolean(),
  hint: z.string(),
});

const operationSchema = z.object({
  id: z.string(),
  label: z.string(),
  description: z.string(),
  readOnly: z.boolean(),
  fields: z.array(fieldSchema),
});

const directoryEntrySchema = z.object({
  provider: z.string(),
  displayName: z.string(),
  description: z.string(),
  monogram: z.string(),
  configured: z.boolean(),
  pkceSupported: z.boolean(),
  scopes: z.array(z.string()),
  connectedAccountCount: z.number(),
  operations: z.array(operationSchema),
});

export type ConnectorDirectoryEntry = z.infer<typeof directoryEntrySchema>;
export type ConnectorOperationInfo = z.infer<typeof operationSchema>;

const directoryResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(directoryEntrySchema),
});

export async function listConnectors(): Promise<ConnectorDirectoryEntry[]> {
  const response = await apiClient.get<unknown>('/connectors');
  return directoryResponseSchema.parse(response.data).data;
}

const authorizeResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    authorizationUrl: z.string().min(1),
    expiresAt: z.string().min(1),
  }),
});

export type AuthorizeResult = z.infer<typeof authorizeResponseSchema>['data'];

export async function startAuthorize(provider: string): Promise<AuthorizeResult> {
  const response = await apiClient.post<unknown>(`/connectors/${encodeURIComponent(provider)}/authorize`);
  return authorizeResponseSchema.parse(response.data).data;
}

const connectedAccountSchema = z.object({
  id: z.string().uuid(),
  provider: z.string(),
  displayName: z.string().nullable().optional(),
  email: z.string().nullable().optional(),
  externalAccountId: z.string(),
  externalTeamId: z.string().nullable().optional(),
  status: z.enum(['CONNECTED', 'EXPIRED', 'REVOKED']),
  grantedScopes: z.string().nullable().optional(),
  accessExpiresAt: z.string().nullable().optional(),
  lastRefreshedAt: z.string().nullable().optional(),
  createdAt: z.string().min(1),
  updatedAt: z.string().min(1),
});

export type ConnectedAccount = z.infer<typeof connectedAccountSchema>;

const accountListResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(connectedAccountSchema),
});
const accountResponseSchema = z.object({
  success: z.literal(true),
  data: connectedAccountSchema,
});

export async function listConnectedAccounts(provider?: string): Promise<ConnectedAccount[]> {
  const response = await apiClient.get<unknown>('/connected-accounts', {
    params: provider ? { provider } : undefined,
  });
  return accountListResponseSchema.parse(response.data).data;
}

export async function getConnectedAccount(id: string): Promise<ConnectedAccount> {
  const response = await apiClient.get<unknown>(`/connected-accounts/${encodeURIComponent(id)}`);
  return accountResponseSchema.parse(response.data).data;
}

export async function testConnectedAccount(id: string): Promise<ConnectedAccount> {
  const response = await apiClient.post<unknown>(`/connected-accounts/${encodeURIComponent(id)}/test`);
  return accountResponseSchema.parse(response.data).data;
}

export async function reconnectConnectedAccount(id: string): Promise<AuthorizeResult> {
  const response = await apiClient.post<unknown>(`/connected-accounts/${encodeURIComponent(id)}/reconnect`);
  return authorizeResponseSchema.parse(response.data).data;
}

export async function disconnectConnectedAccount(id: string): Promise<void> {
  await apiClient.delete(`/connected-accounts/${encodeURIComponent(id)}`);
}

const resourcesResponseSchema = z.object({
  success: z.literal(true),
  data: z.record(z.string(), z.unknown()),
});

export async function listConnectedAccountResources(
  id: string,
  kind?: string,
): Promise<Record<string, unknown>> {
  const response = await apiClient.get<unknown>(
    `/connected-accounts/${encodeURIComponent(id)}/resources`,
    { params: kind ? { kind } : undefined },
  );
  return resourcesResponseSchema.parse(response.data).data;
}
