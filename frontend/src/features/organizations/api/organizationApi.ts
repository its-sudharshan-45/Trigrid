import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';
import type { OrganizationRole, OrganizationSummary } from '../../../stores/organizationStore';

export type { OrganizationRole };

const organizationRoleSchema = z.enum(['OWNER', 'ADMIN', 'EDITOR', 'VIEWER']);

const organizationSchema = z.object({
  id: z.string().uuid(),
  name: z.string().min(1),
  description: z.string().nullable().optional(),
  ownerId: z.string().uuid(),
  role: organizationRoleSchema.nullable().optional(),
  memberCount: z.number().int().nonnegative(),
  createdAt: z.string().min(1),
  updatedAt: z.string().min(1),
});

const memberSchema = z.object({
  id: z.string().uuid(),
  organizationId: z.string().uuid(),
  userId: z.string().uuid(),
  email: z.string().nullable().optional(),
  fullName: z.string().nullable().optional(),
  role: organizationRoleSchema,
  invitedBy: z.string().uuid().nullable().optional(),
  joinedAt: z.string().min(1),
});

const invitationSchema = z.object({
  id: z.string().uuid(),
  organizationId: z.string().uuid(),
  email: z.string().min(1),
  role: organizationRoleSchema,
  status: z.string().min(1),
  expiresAt: z.string().min(1),
  invitedBy: z.string().uuid(),
  respondedAt: z.string().nullable().optional(),
  createdAt: z.string().min(1),
});

const createdInvitationSchema = invitationSchema.extend({
  token: z.string().min(1),
  invitationLink: z.string().min(1),
});

const invitationPreviewSchema = z.object({
  organizationId: z.string().uuid(),
  organizationName: z.string().min(1),
  email: z.string().min(1),
  role: organizationRoleSchema,
  expiresAt: z.string().min(1),
});

export type OrganizationMember = z.infer<typeof memberSchema>;
export type OrganizationInvitation = z.infer<typeof invitationSchema>;
export type CreatedInvitation = z.infer<typeof createdInvitationSchema>;
export type InvitationPreview = z.infer<typeof invitationPreviewSchema>;

function unwrap<T extends z.ZodTypeAny>(schema: T, payload: unknown): z.infer<T> {
  const parsed = z.object({ success: z.literal(true), data: schema }).parse(payload) as {
    data: z.infer<T>;
  };
  return parsed.data;
}

export async function listOrganizations(): Promise<OrganizationSummary[]> {
  const response = await apiClient.get('/organizations');
  return unwrap(z.array(organizationSchema), response.data);
}

export async function createOrganization(input: {
  name: string;
  description?: string;
}): Promise<OrganizationSummary> {
  const response = await apiClient.post('/organizations', input);
  return unwrap(organizationSchema, response.data);
}

export async function getOrganization(organizationId: string): Promise<OrganizationSummary> {
  const response = await apiClient.get(`/organizations/${organizationId}`);
  return unwrap(organizationSchema, response.data);
}

export async function updateOrganization(
  organizationId: string,
  input: { name: string; description?: string },
): Promise<OrganizationSummary> {
  const response = await apiClient.put(`/organizations/${organizationId}`, input);
  return unwrap(organizationSchema, response.data);
}

export async function deleteOrganization(organizationId: string): Promise<void> {
  await apiClient.delete(`/organizations/${organizationId}`);
}

export async function setActiveOrganization(organizationId: string): Promise<OrganizationSummary> {
  const response = await apiClient.post('/organizations/active', { organizationId });
  return unwrap(organizationSchema, response.data);
}

export async function listMembers(organizationId: string): Promise<OrganizationMember[]> {
  const response = await apiClient.get(`/organizations/${organizationId}/members`);
  return unwrap(z.array(memberSchema), response.data);
}

export async function updateMemberRole(
  organizationId: string,
  userId: string,
  role: OrganizationRole,
): Promise<OrganizationMember> {
  const response = await apiClient.put(`/organizations/${organizationId}/members/${userId}/role`, { role });
  return unwrap(memberSchema, response.data);
}

export async function removeMember(organizationId: string, userId: string): Promise<void> {
  await apiClient.delete(`/organizations/${organizationId}/members/${userId}`);
}

export async function inviteMember(
  organizationId: string,
  input: { email: string; role: OrganizationRole },
): Promise<CreatedInvitation> {
  const response = await apiClient.post(`/organizations/${organizationId}/invitations`, input);
  return unwrap(createdInvitationSchema, response.data);
}

export async function listInvitations(organizationId: string): Promise<OrganizationInvitation[]> {
  const response = await apiClient.get(`/organizations/${organizationId}/invitations`);
  return unwrap(z.array(invitationSchema), response.data);
}

export async function cancelInvitation(organizationId: string, invitationId: string): Promise<void> {
  await apiClient.delete(`/organizations/${organizationId}/invitations/${invitationId}`);
}

export async function listMyInvitations(): Promise<OrganizationInvitation[]> {
  const response = await apiClient.get('/organization-invitations/mine');
  return unwrap(z.array(invitationSchema), response.data);
}

export async function previewInvitation(token: string): Promise<InvitationPreview> {
  const response = await apiClient.get('/organization-invitations/preview', { params: { token } });
  return unwrap(invitationPreviewSchema, response.data);
}

export async function acceptInvitation(token: string): Promise<OrganizationMember> {
  const response = await apiClient.post('/organization-invitations/accept', { token });
  return unwrap(memberSchema, response.data);
}

export async function rejectInvitation(token: string): Promise<void> {
  await apiClient.post('/organization-invitations/reject', { token });
}
