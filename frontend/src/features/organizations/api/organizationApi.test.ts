import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { axiosResponse } from '../../../test/testUtils';
import {
  canManageMembers,
  canManageWorkflows,
} from '../../../stores/organizationStore';
import {
  acceptInvitation,
  inviteMember,
  listOrganizations,
  updateMemberRole,
} from './organizationApi';

const ORG_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const USER_ID = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

const org = {
  id: ORG_ID,
  name: 'Acme',
  description: null,
  ownerId: USER_ID,
  role: 'OWNER',
  memberCount: 2,
  createdAt: '2026-12-26T10:00:00Z',
  updatedAt: '2026-12-26T10:00:00Z',
};

describe('organizationApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists organizations with the caller role', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [org] }),
    );
    const result = await listOrganizations();
    expect(getSpy).toHaveBeenCalledWith('/organizations');
    expect(result[0]?.role).toBe('OWNER');
    expect(result[0]?.memberCount).toBe(2);
  });

  it('creates an invitation and surfaces the one-time link', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          id: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
          organizationId: ORG_ID,
          email: 'ed@example.com',
          role: 'EDITOR',
          status: 'PENDING',
          expiresAt: '2027-01-02T10:00:00Z',
          invitedBy: USER_ID,
          createdAt: '2026-12-26T10:00:00Z',
          token: 'raw-token',
          invitationLink: 'http://localhost:5173/invitations/accept?token=raw-token',
        },
      }),
    );
    const result = await inviteMember(ORG_ID, { email: 'ed@example.com', role: 'EDITOR' });
    expect(postSpy).toHaveBeenCalledWith(`/organizations/${ORG_ID}/invitations`, {
      email: 'ed@example.com',
      role: 'EDITOR',
    });
    expect(result.invitationLink).toContain('raw-token');
  });

  it('updates a member role and accepts an invitation by token', async () => {
    vi.spyOn(apiClient, 'put').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          id: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
          organizationId: ORG_ID,
          userId: USER_ID,
          email: 'ed@example.com',
          fullName: 'Ed',
          role: 'VIEWER',
          joinedAt: '2026-12-26T10:00:00Z',
        },
      }),
    );
    const updated = await updateMemberRole(ORG_ID, USER_ID, 'VIEWER');
    expect(updated.role).toBe('VIEWER');

    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: {
          id: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
          organizationId: ORG_ID,
          userId: USER_ID,
          email: 'ed@example.com',
          fullName: 'Ed',
          role: 'EDITOR',
          joinedAt: '2026-12-26T10:00:00Z',
        },
      }),
    );
    const joined = await acceptInvitation('raw-token');
    expect(joined.role).toBe('EDITOR');
  });

  it('rejects malformed organization payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [{ id: 'not-an-org' }] }),
    );
    await expect(listOrganizations()).rejects.toThrow();
  });

  it('role helpers hide management actions from viewers/editors appropriately', () => {
    expect(canManageMembers('OWNER')).toBe(true);
    expect(canManageMembers('ADMIN')).toBe(true);
    expect(canManageMembers('EDITOR')).toBe(false);
    expect(canManageMembers('VIEWER')).toBe(false);
    expect(canManageWorkflows('EDITOR')).toBe(true);
    expect(canManageWorkflows('VIEWER')).toBe(false);
    expect(canManageWorkflows(null)).toBe(false);
  });
});
