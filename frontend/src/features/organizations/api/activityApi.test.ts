import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { canViewAuditLog } from '../../../stores/organizationStore';
import { axiosResponse, auditEvent, auditListEnvelope, TEST_AUDIT_EVENT_ID, TEST_ORG_ID } from '../../../test/testUtils';
import { getAuditEvent, listActivity } from './activityApi';

describe('activityApi', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists activity with filters and pagination', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse(auditListEnvelope([auditEvent()])),
    );

    const result = await listActivity(TEST_ORG_ID, {
      actionType: 'WORKFLOW_CREATED',
      page: 0,
      size: 20,
    });

    expect(getSpy).toHaveBeenCalledWith(`/organizations/${TEST_ORG_ID}/activity`, {
      params: { actionType: 'WORKFLOW_CREATED', page: 0, size: 20 },
    });
    expect(result.items[0]?.description).toContain('Customer onboarding');
    expect(result.pagination.totalElements).toBe(1);
  });

  it('fetches a single audit event for the detail view', async () => {
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({
        success: true,
        data: auditEvent({ metadata: { previousRole: 'EDITOR', newRole: 'VIEWER' } }),
      }),
    );

    const result = await getAuditEvent(TEST_ORG_ID, TEST_AUDIT_EVENT_ID);

    expect(getSpy).toHaveBeenCalledWith(`/organizations/${TEST_ORG_ID}/audit-logs/${TEST_AUDIT_EVENT_ID}`);
    expect(result.actionType).toBe('WORKFLOW_CREATED');
  });

  it('rejects malformed activity payloads', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce(
      axiosResponse({ success: true, data: [{ id: 'not-an-event' }], pagination: {} }),
    );
    await expect(listActivity(TEST_ORG_ID)).rejects.toThrow();
  });

  it('canViewAuditLog is OWNER/ADMIN only', () => {
    expect(canViewAuditLog('OWNER')).toBe(true);
    expect(canViewAuditLog('ADMIN')).toBe(true);
    expect(canViewAuditLog('EDITOR')).toBe(false);
    expect(canViewAuditLog('VIEWER')).toBe(false);
    expect(canViewAuditLog(null)).toBe(false);
  });
});
