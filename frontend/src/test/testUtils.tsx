import { AxiosError, AxiosHeaders } from 'axios';
import type { AxiosResponse } from 'axios';
import { render } from '@testing-library/react';
import { App } from '../App';
import type {
  CreatedWorkflow,
  WorkflowPagination,
  WorkflowSummary,
} from '../features/workflows/api/workflowApi';
import { useAuthStore } from '../stores/authStore';
import type { AuthUser } from '../stores/authStore';

export const TEST_USER: AuthUser = {
  id: '11111111-1111-4111-8111-111111111111',
  email: 'asha@example.com',
  fullName: 'Asha Kumar',
  role: 'USER',
};

export const TEST_TOKEN = 'test-access-token';

export const TEST_WORKFLOW_ID = '22222222-2222-4222-8222-222222222222';

export function resetAuthState() {
  useAuthStore.setState({ accessToken: null, user: null });
  localStorage.clear();
  sessionStorage.clear();
}

export function authenticate(user: AuthUser = TEST_USER, token: string = TEST_TOKEN) {
  useAuthStore.setState({ accessToken: token, user });
}

export function renderAppAt(path: string) {
  window.history.pushState({}, '', path);
  return render(<App />);
}

export function currentPath(): string {
  return `${window.location.pathname}${window.location.search}`;
}

export function axiosResponse<T>(data: T, status = 200): AxiosResponse<T> {
  return {
    data,
    status,
    statusText: status === 204 ? 'No Content' : 'OK',
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
  };
}

export function apiError(
  status: number,
  error: { code: string; message: string; details?: unknown; traceId?: string },
): AxiosError {
  const response: AxiosResponse = {
    data: {
      success: false,
      error: {
        code: error.code,
        message: error.message,
        ...(error.details !== undefined ? { details: error.details } : {}),
        traceId: error.traceId ?? 'test-trace-id',
      },
      timestamp: '2026-12-19T10:00:00Z',
    },
    status,
    statusText: 'Error',
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
  };
  return new AxiosError('Request failed', 'ERR_BAD_REQUEST', undefined, undefined, response);
}

export function loginEnvelope(user: AuthUser = TEST_USER) {
  return {
    success: true,
    data: {
      accessToken: TEST_TOKEN,
      tokenType: 'Bearer',
      expiresIn: 1800,
      user: {
        id: user.id,
        email: user.email,
        fullName: user.fullName,
        role: user.role,
      },
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function userEnvelope(user: AuthUser = TEST_USER) {
  return {
    success: true,
    data: {
      id: user.id,
      email: user.email,
      fullName: user.fullName,
      role: user.role,
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function workflowSummary(overrides: Partial<WorkflowSummary> = {}): WorkflowSummary {
  return {
    id: TEST_WORKFLOW_ID,
    name: 'Customer onboarding',
    description: 'Welcome new customers',
    status: 'ACTIVE',
    triggerType: 'WEBHOOK',
    latestVersion: 2,
    updatedAt: '2026-12-19T10:00:00Z',
    ...overrides,
  };
}

export function workflowListEnvelope(
  items: WorkflowSummary[],
  pagination: WorkflowPagination = {
    page: 0,
    size: 10,
    totalElements: items.length,
    totalPages: items.length === 0 ? 0 : 1,
  },
) {
  return {
    success: true as const,
    data: items,
    pagination,
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function createdWorkflowEnvelope(overrides: Partial<CreatedWorkflow> = {}) {
  return {
    success: true as const,
    data: {
      id: TEST_WORKFLOW_ID,
      name: 'Customer onboarding',
      status: 'DRAFT' as const,
      latestVersion: 1,
      createdAt: '2026-12-19T10:00:00Z',
      ...overrides,
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}
