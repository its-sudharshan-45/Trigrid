import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';

/**
 * Phase 11: organization audit/activity API. Mirrors the backend enums in
 * `com.trigrid.common.security.AuditActionType` / `AuditResourceType`.
 * Read-only: audit records are append-only and never mutated via the API.
 * Access (OWNER/ADMIN) is enforced by the backend; the UI only hides hints.
 */

export const AUDIT_ACTION_TYPES = [
  'ORGANIZATION_CREATED',
  'ORGANIZATION_UPDATED',
  'ORGANIZATION_DELETED',
  'MEMBER_INVITED',
  'MEMBER_JOINED',
  'MEMBER_ROLE_CHANGED',
  'MEMBER_REMOVED',
  'MEMBER_LEFT',
  'INVITATION_CANCELLED',
  'INVITATION_REJECTED',
  'WORKFLOW_CREATED',
  'WORKFLOW_UPDATED',
  'WORKFLOW_DELETED',
  'WORKFLOW_ACTIVATED',
  'WORKFLOW_DEACTIVATED',
  'WORKFLOW_WEBHOOK_SECRET_ROTATED',
  'INTEGRATION_CREATED',
  'INTEGRATION_CONFIGURATION_UPDATED',
  'INTEGRATION_ACTIVATED',
  'INTEGRATION_DEACTIVATED',
  'INTEGRATION_DELETED',
  'CONNECTED_ACCOUNT_CONNECTED',
  'CONNECTED_ACCOUNT_DISCONNECTED',
  'EXECUTION_CANCEL_REQUESTED',
  'EXECUTION_RETRY_REQUESTED',
  'ACCESS_DENIED',
  'AUTHORIZATION_FAILURE',
] as const;

export const AUDIT_RESOURCE_TYPES = [
  'ORGANIZATION',
  'ORGANIZATION_MEMBER',
  'ORGANIZATION_INVITATION',
  'WORKFLOW',
  'INTEGRATION',
  'CONNECTED_ACCOUNT',
  'EXECUTION',
] as const;

const auditActionTypeSchema = z.enum(AUDIT_ACTION_TYPES);
const auditResourceTypeSchema = z.enum(AUDIT_RESOURCE_TYPES);

const auditEventSchema = z.object({
  id: z.string().uuid(),
  organizationId: z.string().uuid().nullable().optional(),
  actorId: z.string().uuid().nullable().optional(),
  actorEmail: z.string().nullable().optional(),
  actorDisplayName: z.string().nullable().optional(),
  actionType: auditActionTypeSchema,
  resourceType: auditResourceTypeSchema,
  resourceId: z.string().uuid().nullable().optional(),
  resourceName: z.string().nullable().optional(),
  description: z.string(),
  metadata: z.unknown().optional(),
  requestId: z.string().nullable().optional(),
  createdAt: z.string().min(1),
});

const paginationSchema = z.object({
  page: z.number().int().nonnegative(),
  size: z.number().int().positive(),
  totalElements: z.number().int().nonnegative(),
  totalPages: z.number().int().nonnegative(),
});

const listResponseSchema = z.object({
  success: z.literal(true),
  data: z.array(auditEventSchema),
  pagination: paginationSchema,
});

const detailResponseSchema = z.object({
  success: z.literal(true),
  data: auditEventSchema,
});

export type AuditActionType = z.infer<typeof auditActionTypeSchema>;
export type AuditResourceType = z.infer<typeof auditResourceTypeSchema>;
export type AuditEvent = z.infer<typeof auditEventSchema>;
export type AuditPagination = z.infer<typeof paginationSchema>;

export type ListActivityParams = {
  actionType?: AuditActionType;
  actorId?: string;
  resourceType?: AuditResourceType;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
};

export type ActivityListResult = {
  items: AuditEvent[];
  pagination: AuditPagination;
};

export async function listActivity(
  organizationId: string,
  params: ListActivityParams = {},
): Promise<ActivityListResult> {
  const response = await apiClient.get<unknown>(`/organizations/${organizationId}/activity`, { params });
  const parsed = listResponseSchema.parse(response.data);
  return { items: parsed.data, pagination: parsed.pagination };
}

export async function getAuditEvent(
  organizationId: string,
  eventId: string,
): Promise<AuditEvent> {
  const response = await apiClient.get<unknown>(`/organizations/${organizationId}/audit-logs/${eventId}`);
  return detailResponseSchema.parse(response.data).data;
}
