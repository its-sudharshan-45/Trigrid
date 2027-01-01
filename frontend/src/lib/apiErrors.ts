import axios from 'axios';
import { z } from 'zod';

export type FieldErrors = Record<string, string>;

export type ApiErrorInfo = {
  code: string;
  message: string;
  fieldErrors: FieldErrors;
  traceId?: string;
  status?: number;
};

const errorEnvelopeSchema = z.object({
  success: z.literal(false),
  error: z.object({
    code: z.string().min(1),
    message: z.string(),
    details: z.unknown().optional(),
    traceId: z.string().optional(),
  }),
});

const fieldViolationSchema = z.object({
  field: z.string().min(1),
  message: z.string().min(1),
});

const FRIENDLY_MESSAGES: Record<string, string> = {
  EMAIL_ALREADY_REGISTERED: 'An account with this email already exists. Try signing in instead.',
  INVALID_CREDENTIALS: 'Email or password is incorrect.',
  CURRENT_PASSWORD_INCORRECT: 'Your current password is incorrect.',
  VALIDATION_FAILED: 'Please check the highlighted fields and try again.',
  TOKEN_EXPIRED: 'Your session has expired. Please sign in again.',
  TOKEN_INVALID: 'Your session is no longer valid. Please sign in again.',
  ACCESS_DENIED: 'You do not have permission to perform this action.',
  ACCOUNT_LOCKED: 'This account is temporarily locked. Try again later.',
  RATE_LIMITED: 'Too many attempts. Wait a moment and try again.',
  WORKFLOW_NOT_FOUND: 'This workflow could not be found. It may have been deleted.',
  WORKFLOW_NAME_TAKEN: 'A workflow with this name already exists.',
  WORKFLOW_INVALID: 'The workflow definition is invalid. Check its nodes and connections.',
  VERSION_CONFLICT: 'This workflow changed while you were editing. Reload and try again.',
  WORKFLOW_NOT_ACTIVE: 'This workflow is not active.',
  EXECUTION_NOT_FOUND: 'This execution could not be found.',
  INTEGRATION_NOT_FOUND: 'This integration could not be found.',
  INTEGRATION_NAME_TAKEN: 'An integration with this name already exists.',
  INTEGRATION_IN_USE: 'This integration is in use by an active workflow.',
  WEBHOOK_NOT_FOUND: 'This webhook URL is not recognized.',
  WEBHOOK_SIGNATURE_INVALID: 'Webhook signature verification failed.',
  PAYLOAD_TOO_LARGE: 'The payload is too large.',
  MALFORMED_JSON: 'The request body is not valid JSON.',
  INVALID_STATE_TRANSITION: 'This action is not allowed in the workflow’s current state.',
  NETWORK_ERROR: 'Unable to reach the server. Check your connection and try again.',
  ORGANIZATION_NOT_FOUND: 'This organization could not be found.',
  ORGANIZATION_MEMBER_NOT_FOUND: 'This member could not be found.',
  MEMBER_ALREADY_EXISTS: 'This user is already a member of the organization.',
  INVITATION_NOT_FOUND: 'This invitation could not be found.',
  INVITATION_INVALID: 'This invitation link is invalid or has already been used.',
  INVITATION_EXPIRED: 'This invitation has expired. Ask for a new invitation.',
  INVITATION_ALREADY_EXISTS: 'A pending invitation already exists for this email.',
  INVITATION_EMAIL_MISMATCH: 'This invitation was sent to a different email address.',
  INVITATION_NOT_PENDING: 'This invitation is no longer pending.',
  AUDIT_EVENT_NOT_FOUND: 'This audit event could not be found.',
  UNEXPECTED_ERROR: 'Something went wrong. Please try again.',
};

function extractFieldErrors(details: unknown): FieldErrors {
  if (!Array.isArray(details)) {
    return {};
  }
  const fieldErrors: FieldErrors = {};
  for (const item of details) {
    const parsed = fieldViolationSchema.safeParse(item);
    if (!parsed.success) {
      continue;
    }
    const { field, message } = parsed.data;
    if (fieldErrors[field] === undefined) {
      fieldErrors[field] = capitalise(message);
    }
  }
  return fieldErrors;
}

function capitalise(message: string): string {
  if (message.length === 0) {
    return message;
  }
  return message.charAt(0).toUpperCase() + message.slice(1);
}

/**
 * Normalises Axios and backend errors into a safe, readable shape.
 * Raw server messages, stack traces, and technical Axios text never reach the UI.
 */
export function extractApiError(error: unknown): ApiErrorInfo {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status;
    if (error.response === undefined) {
      return {
        code: 'NETWORK_ERROR',
        message: FRIENDLY_MESSAGES.NETWORK_ERROR ?? 'Unable to reach the server.',
        fieldErrors: {},
      };
    }

    const parsedEnvelope = errorEnvelopeSchema.safeParse(error.response.data);
    if (parsedEnvelope.success) {
      const { code, details, traceId } = parsedEnvelope.data.error;
      const message = FRIENDLY_MESSAGES[code] ?? FRIENDLY_MESSAGES.UNEXPECTED_ERROR ?? 'Something went wrong.';
      return {
        code,
        message,
        fieldErrors: extractFieldErrors(details),
        ...(traceId !== undefined ? { traceId } : {}),
        ...(status !== undefined ? { status } : {}),
      };
    }

    return {
      code: 'UNEXPECTED_ERROR',
      message: FRIENDLY_MESSAGES.UNEXPECTED_ERROR ?? 'Something went wrong. Please try again.',
      fieldErrors: {},
      ...(status !== undefined ? { status } : {}),
    };
  }

  return {
    code: 'UNEXPECTED_ERROR',
    message: FRIENDLY_MESSAGES.UNEXPECTED_ERROR ?? 'Something went wrong. Please try again.',
    fieldErrors: {},
  };
}
