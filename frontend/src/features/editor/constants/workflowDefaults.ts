import type { RetryPolicy, WorkflowDefinition } from '../../../types/workflow';

export type WorkflowSettings = WorkflowDefinition['settings'];

/** Mirrors the engine defaults documented in 06_WORKFLOW_ENGINE.md §2.1 and §10.1. */
export const DEFAULT_RETRY_POLICY: RetryPolicy = {
  maxRetries: 3,
  initialDelayMs: 5000,
  multiplier: 2,
  maxDelayMs: 60000,
  jitter: 0.1,
};

export const DEFAULT_WORKFLOW_SETTINGS: WorkflowSettings = {
  timeoutSeconds: 300,
  retryPolicy: DEFAULT_RETRY_POLICY,
};

/** Returns a fresh settings object so callers never share mutable retry objects. */
export function createDefaultWorkflowSettings(): WorkflowSettings {
  return {
    timeoutSeconds: DEFAULT_WORKFLOW_SETTINGS.timeoutSeconds,
    retryPolicy: { ...DEFAULT_RETRY_POLICY },
  };
}
