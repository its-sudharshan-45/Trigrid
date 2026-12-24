import axios from 'axios';
import { z } from 'zod';
import type { NodeErrorsByNodeId, NodeValidationError } from '../types/nodeValidation';

export type WorkflowValidationIssues = {
  nodeErrors: NodeErrorsByNodeId;
  generalErrors: string[];
};

const errorEnvelopeSchema = z.object({
  success: z.literal(false),
  error: z.object({
    code: z.string().min(1),
    details: z.unknown().optional(),
  }),
});

const fieldViolationSchema = z.object({
  field: z.string().min(1),
  message: z.string().min(1),
});

const workflowValidationDetailSchema = z.object({
  nodeId: z.string().nullable().optional(),
  code: z.string().min(1),
  message: z.string().min(1),
});

/**
 * Save-time validation reports definition errors as
 * `node '<id>': <CODE> - <message>` field violations on `definition`.
 */
const NODE_PREFIXED_MESSAGE_PATTERN = /^node '([^']+)': ([A-Z0-9_]+) - ([\s\S]+)$/;
const NODE_ID_MESSAGE_PATTERN = /^Node ID '([^']+)'/;

function capitalise(value: string): string {
  if (value.length === 0) {
    return value;
  }
  return value.charAt(0).toUpperCase() + value.slice(1);
}

function formatFieldName(field: string): string {
  const spaced = field
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_-]+/g, ' ')
    .trim();
  return capitalise(spaced === '' ? field : spaced);
}

function addNodeError(
  issues: WorkflowValidationIssues,
  nodeId: string,
  error: NodeValidationError,
): void {
  const existing = issues.nodeErrors[nodeId];
  if (existing === undefined) {
    issues.nodeErrors[nodeId] = [error];
    return;
  }
  if (!existing.some((item) => item.code === error.code && item.message === error.message)) {
    existing.push(error);
  }
}

function addGeneralError(issues: WorkflowValidationIssues, message: string): void {
  if (!issues.generalErrors.includes(message)) {
    issues.generalErrors.push(message);
  }
}

function collectStructuredDetails(
  details: unknown,
  issues: WorkflowValidationIssues,
): void {
  if (!Array.isArray(details)) {
    return;
  }
  for (const item of details) {
    const parsed = workflowValidationDetailSchema.safeParse(item);
    if (!parsed.success) {
      continue;
    }
    const { nodeId, code, message } = parsed.data;
    if (nodeId !== undefined && nodeId !== null && nodeId.trim() !== '') {
      addNodeError(issues, nodeId, { code, message });
    } else {
      addGeneralError(issues, message);
    }
  }
}

function collectFieldViolations(details: unknown, issues: WorkflowValidationIssues): void {
  if (!Array.isArray(details)) {
    return;
  }
  for (const item of details) {
    const parsed = fieldViolationSchema.safeParse(item);
    if (!parsed.success) {
      continue;
    }
    const { field, message } = parsed.data;

    if (field !== 'definition') {
      addGeneralError(issues, `${formatFieldName(field)}: ${capitalise(message)}`);
      continue;
    }

    const nodeMatch = NODE_PREFIXED_MESSAGE_PATTERN.exec(message);
    if (nodeMatch !== null) {
      const nodeId = nodeMatch[1];
      const code = nodeMatch[2];
      const nodeMessage = nodeMatch[3];
      if (nodeId !== undefined && code !== undefined && nodeMessage !== undefined) {
        addNodeError(issues, nodeId, { code, message: nodeMessage });
        continue;
      }
    }

    const nodeIdMatch = NODE_ID_MESSAGE_PATTERN.exec(message);
    if (nodeIdMatch !== null) {
      const nodeId = nodeIdMatch[1];
      if (nodeId !== undefined) {
        addNodeError(issues, nodeId, { code: null, message });
        continue;
      }
    }

    addGeneralError(issues, message);
  }
}

/**
 * Extracts node-scoped and general definition validation errors from backend
 * error envelopes. Handles both save-time `400 VALIDATION_FAILED` field
 * violations and full-validation `422 WORKFLOW_INVALID` detail objects.
 */
export function extractWorkflowValidationErrors(error: unknown): WorkflowValidationIssues {
  const issues: WorkflowValidationIssues = { nodeErrors: {}, generalErrors: [] };
  if (!axios.isAxiosError(error)) {
    return issues;
  }

  const parsedEnvelope = errorEnvelopeSchema.safeParse(error.response?.data);
  if (!parsedEnvelope.success) {
    return issues;
  }

  const { code, details } = parsedEnvelope.data.error;
  if (code === 'WORKFLOW_INVALID') {
    collectStructuredDetails(details, issues);
  } else if (code === 'VALIDATION_FAILED') {
    collectFieldViolations(details, issues);
  }
  return issues;
}
