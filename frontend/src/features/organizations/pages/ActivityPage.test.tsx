import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { useOrganizationStore } from '../../../stores/organizationStore';
import {
  apiError,
  auditDetailEnvelope,
  auditEvent,
  auditListEnvelope,
  authenticate,
  axiosResponse,
  renderAppAt,
  resetAuthState,
  TEST_ORG_ID,
  TEST_USER,
} from '../../../test/testUtils';

const MEMBER = {
  id: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
  organizationId: TEST_ORG_ID,
  userId: TEST_USER.id,
  email: TEST_USER.email,
  fullName: TEST_USER.fullName,
  role: 'OWNER',
  invitedBy: null,
  joinedAt: '2026-12-19T10:00:00Z',
};

const ACTIVITY_PATH = `/organizations/${TEST_ORG_ID}/activity`;

function mockActivityApi(list: () => Promise<unknown>) {
  return vi.spyOn(apiClient, 'get').mockImplementation(((url: string) => {
    if (typeof url === 'string' && url.endsWith('/members')) {
      return Promise.resolve(axiosResponse({ success: true, data: [MEMBER] }));
    }
    if (typeof url === 'string' && url.includes('/audit-logs/')) {
      return Promise.resolve(axiosResponse(auditDetailEnvelope()));
    }
    return list();
  }) as never);
}

describe('ActivityPage', () => {
  beforeEach(() => {
    resetAuthState();
    useOrganizationStore.setState({
      organizations: [
        {
          id: TEST_ORG_ID,
          name: 'Acme',
          ownerId: TEST_USER.id,
          role: 'OWNER',
          memberCount: 1,
          createdAt: '2026-12-19T10:00:00Z',
          updatedAt: '2026-12-19T10:00:00Z',
        },
      ],
      activeOrganizationId: TEST_ORG_ID,
    });
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
    useOrganizationStore.setState({ organizations: [], activeOrganizationId: null });
  });

  it('renders activity rows with actor, action, and resource', async () => {
    authenticate();
    mockActivityApi(() => Promise.resolve(axiosResponse(auditListEnvelope([auditEvent()]))));

    renderAppAt(ACTIVITY_PATH);

    expect(await screen.findByText(/Customer onboarding.*was created/)).toBeInTheDocument();
    expect(screen.getByText('Workflow created')).toBeInTheDocument();
    // Full name/email also appear in the layout header, so assert presence broadly.
    expect(screen.getAllByText(TEST_USER.fullName).length).toBeGreaterThan(0);
    expect(screen.getAllByText(TEST_USER.email).length).toBeGreaterThan(0);
  });

  it('shows an empty state when there is no activity', async () => {
    authenticate();
    mockActivityApi(() => Promise.resolve(axiosResponse(auditListEnvelope([]))));

    renderAppAt(ACTIVITY_PATH);

    expect(await screen.findByText('No activity yet')).toBeInTheDocument();
  });

  it('shows a friendly error with retry when loading fails', async () => {
    authenticate();
    mockActivityApi(() =>
      Promise.reject(apiError(500, { code: 'INTERNAL_ERROR', message: 'An unexpected error occurred.' })),
    );

    renderAppAt(ACTIVITY_PATH);

    expect(await screen.findByRole('alert')).toHaveTextContent(/something went wrong/i);
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('shows a restricted state instead of the feed when access is denied', async () => {
    authenticate();
    mockActivityApi(() =>
      Promise.reject(apiError(403, { code: 'ACCESS_DENIED', message: 'Access denied.' })),
    );

    renderAppAt(ACTIVITY_PATH);

    expect(
      await screen.findByText(/Only organization owners and admins can view audit activity/),
    ).toBeInTheDocument();
  });

  it('refetches with the selected action filter and resets to the first page', async () => {
    authenticate();
    const getSpy = mockActivityApi(() =>
      Promise.resolve(axiosResponse(auditListEnvelope([auditEvent()]))),
    );

    renderAppAt(ACTIVITY_PATH);
    await screen.findByText(/Customer onboarding.*was created/);

    fireEvent.change(screen.getByLabelText('Action type'), { target: { value: 'WORKFLOW_DELETED' } });

    await waitFor(() => {
      expect(getSpy).toHaveBeenCalledWith(`${'/organizations'}/${TEST_ORG_ID}/activity`, {
        params: { page: 0, size: 20, actionType: 'WORKFLOW_DELETED' },
      });
    });
  });

  it('paginates through the feed', async () => {
    authenticate();
    const getSpy = mockActivityApi(() =>
      Promise.resolve(
        axiosResponse(
          auditListEnvelope([auditEvent()], { page: 0, size: 20, totalElements: 21, totalPages: 2 }),
        ),
      ),
    );

    renderAppAt(ACTIVITY_PATH);
    await screen.findByText(/Customer onboarding.*was created/);
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));

    await waitFor(() => {
      expect(getSpy).toHaveBeenCalledWith(`/organizations/${TEST_ORG_ID}/activity`, {
        params: { page: 1, size: 20 },
      });
    });
  });

  it('loads event details when Details is clicked', async () => {
    authenticate();
    mockActivityApi(() => Promise.resolve(axiosResponse(auditListEnvelope([auditEvent()]))));

    renderAppAt(ACTIVITY_PATH);
    await screen.findByText(/Customer onboarding.*was created/);

    fireEvent.click(screen.getByRole('button', { name: 'Details' }));

    expect(await screen.findByText('Event details')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByText(/"version": 1/)).toBeInTheDocument();
    });
  });
});
