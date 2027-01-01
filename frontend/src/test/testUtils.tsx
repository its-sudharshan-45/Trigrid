import { AxiosError, AxiosHeaders } from 'axios';
import type { AxiosResponse } from 'axios';
import { render } from '@testing-library/react';
import { App } from '../App';
import type {
  CreatedWorkflow,
  WorkflowDetail,
  WorkflowPagination,
  WorkflowStatusResult,
  WorkflowSummary,
} from '../features/workflows/api/workflowApi';
import type {
  ExecutionDetail,
  ExecutionLog,
  ExecutionPagination,
  ExecutionSummary,
} from '../features/executions/api/executionApi';
import type { AuditEvent, AuditPagination } from '../features/organizations/api/activityApi';
import { useAuthStore } from '../stores/authStore';
import type { AuthUser } from '../stores/authStore';
import { SIMPLE_WORKFLOW_DEFINITION } from './workflowFixtures';

export const TEST_USER: AuthUser = {
  id: '11111111-1111-4111-8111-111111111111',
  email: 'asha@example.com',
  fullName: 'Asha Kumar',
  role: 'USER',
};

export const TEST_TOKEN = 'test-access-token';

export const TEST_WORKFLOW_ID = '22222222-2222-4222-8222-222222222222';

export const TEST_EXECUTION_ID = '55555555-5555-4555-8555-555555555555';

export const TEST_ORG_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

export const TEST_AUDIT_EVENT_ID = '66666666-6666-4666-8666-666666666666';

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

export function workflowDetail(overrides: Partial<WorkflowDetail> = {}): WorkflowDetail {
  return {
    id: TEST_WORKFLOW_ID,
    name: 'Customer onboarding',
    description: 'Welcome new customers',
    status: 'ACTIVE',
    latestVersion: 2,
    activeVersion: 2,
    definition: SIMPLE_WORKFLOW_DEFINITION,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-19T10:00:00Z',
    ...overrides,
  };
}

export function workflowDetailEnvelope(overrides: Partial<WorkflowDetail> = {}) {
  return {
    success: true as const,
    data: workflowDetail(overrides),
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function executionSummary(overrides: Partial<ExecutionSummary> = {}): ExecutionSummary {
  return {
    id: TEST_EXECUTION_ID,
    workflowId: TEST_WORKFLOW_ID,
    workflowName: 'Customer onboarding',
    workflowVersion: 2,
    status: 'SUCCESS',
    triggerType: 'MANUAL',
    createdAt: '2026-12-19T10:00:00Z',
    durationMs: 842,
    ...overrides,
  };
}

export function executionListEnvelope(
  items: ExecutionSummary[],
  pagination: ExecutionPagination = {
    page: 0,
    size: 20,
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

export function executionStep(overrides: Record<string, unknown> = {}) {
  return {
    nodeId: 'log_1',
    nodeType: 'ACTION_LOG',
    nodeName: 'Log welcome',
    status: 'SUCCESS' as const,
    attempt: 1,
    input: { message: 'Hello ravi@example.com' },
    output: { logged: true },
    durationMs: 3,
    ...overrides,
  };
}

export function executionDetail(overrides: Partial<ExecutionDetail> = {}): ExecutionDetail {
  return {
    ...executionSummary(),
    triggerPayload: { email: 'ravi@example.com' },
    steps: [executionStep()],
    ...overrides,
  };
}

export function executionDetailEnvelope(overrides: Partial<ExecutionDetail> = {}) {
  return {
    success: true as const,
    data: executionDetail(overrides),
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function executionLog(overrides: Partial<ExecutionLog> = {}): ExecutionLog {
  return {
    id: 101,
    executionId: TEST_EXECUTION_ID,
    stepNodeId: 'log_1',
    level: 'INFO',
    message: "Node 'Log welcome' completed successfully.",
    createdAt: '2026-12-19T10:00:01Z',
    ...overrides,
  };
}

export function executionLogsEnvelope(items: ExecutionLog[]) {
  return {
    success: true as const,
    data: items,
    pagination: {
      page: 0,
      size: 100,
      totalElements: items.length,
      totalPages: items.length === 0 ? 0 : 1,
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function auditEvent(overrides: Partial<AuditEvent> = {}): AuditEvent {
  return {
    id: TEST_AUDIT_EVENT_ID,
    organizationId: TEST_ORG_ID,
    actorId: TEST_USER.id,
    actorEmail: TEST_USER.email,
    actorDisplayName: TEST_USER.fullName,
    actionType: 'WORKFLOW_CREATED',
    resourceType: 'WORKFLOW',
    resourceId: TEST_WORKFLOW_ID,
    resourceName: 'Customer onboarding',
    description: "'Customer onboarding' was created",
    metadata: { version: 1 },
    requestId: 'test-trace-id',
    createdAt: '2026-12-19T10:00:00Z',
    ...overrides,
  };
}

export function auditListEnvelope(
  items: AuditEvent[],
  pagination: AuditPagination = {
    page: 0,
    size: 20,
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

export function auditDetailEnvelope(overrides: Partial<AuditEvent> = {}) {
  return {
    success: true as const,
    data: auditEvent(overrides),
    timestamp: '2026-12-19T10:00:00Z',
  };
}

export function workflowStatusEnvelope(overrides: Partial<WorkflowStatusResult> = {}) {
  return {
    success: true as const,
    data: {
      id: TEST_WORKFLOW_ID,
      status: 'ACTIVE' as const,
      activeVersion: 2,
      ...overrides,
    },
    timestamp: '2026-12-19T10:00:00Z',
  };
}
