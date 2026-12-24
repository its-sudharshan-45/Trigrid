import { AxiosError } from 'axios';
import { describe, expect, it } from 'vitest';
import { apiError } from '../../../test/testUtils';
import { extractWorkflowValidationErrors } from './workflowValidationErrors';

describe('extractWorkflowValidationErrors', () => {
  it('maps save-time definition field violations onto nodes and general errors', () => {
    const issues = extractWorkflowValidationErrors(
      apiError(400, {
        code: 'VALIDATION_FAILED',
        message: 'Request validation failed.',
        details: [
          {
            field: 'definition',
            message: "node 'log_1': MISSING_FIELD - 'message' is required",
          },
          {
            field: 'definition',
            message: "node 'log_1': MISSING_FIELD - 'message' is required",
          },
          {
            field: 'definition',
            message: "node 'email_1': INVALID_CONFIG - 'to' is not a valid expression",
          },
          { field: 'definition', message: "'edges' must be an array" },
          { field: 'definition', message: "Node ID 'bad id' must match [a-zA-Z0-9_-]{1,64}" },
          { field: 'name', message: 'must not be blank' },
          { field: 'baseVersion', message: 'must be at least 1' },
          { field: 'definition', message: '' },
          { field: 'definition', message: 42 },
          'not a violation',
        ],
      }),
    );

    expect(issues.nodeErrors).toEqual({
      log_1: [{ code: 'MISSING_FIELD', message: "'message' is required" }],
      email_1: [
        { code: 'INVALID_CONFIG', message: "'to' is not a valid expression" },
      ],
      'bad id': [
        {
          code: null,
          message: "Node ID 'bad id' must match [a-zA-Z0-9_-]{1,64}",
        },
      ],
    });
    expect(issues.generalErrors).toEqual([
      "'edges' must be an array",
      'Name: Must not be blank',
      'Base Version: Must be at least 1',
    ]);
  });

  it('maps structured WORKFLOW_INVALID details onto nodes and general errors', () => {
    const issues = extractWorkflowValidationErrors(
      apiError(422, {
        code: 'WORKFLOW_INVALID',
        message: 'Workflow definition failed validation.',
        details: [
          {
            nodeId: 'email_1',
            code: 'MISSING_FIELD',
            message: "'to' is required",
          },
          {
            nodeId: 'email_1',
            code: 'MISSING_FIELD',
            message: "'to' is required",
          },
          {
            nodeId: null,
            code: 'NO_TRIGGER',
            message: 'Workflow definition must contain exactly one trigger node',
          },
          {
            code: 'CYCLE_DETECTED',
            message: 'Workflow graph must be acyclic',
          },
          { nodeId: 'log_2', code: 'UNREACHABLE_NODE', message: 'Node is not connected to the trigger' },
          { nodeId: 'missing-code', message: 'ignored' },
          null,
        ],
      }),
    );

    expect(issues.nodeErrors).toEqual({
      email_1: [{ code: 'MISSING_FIELD', message: "'to' is required" }],
      log_2: [
        { code: 'UNREACHABLE_NODE', message: 'Node is not connected to the trigger' },
      ],
    });
    expect(issues.generalErrors).toEqual([
      'Workflow definition must contain exactly one trigger node',
      'Workflow graph must be acyclic',
    ]);
  });

  it('ignores non-validation errors, malformed envelopes, and missing details', () => {
    expect(extractWorkflowValidationErrors(new Error('not an axios error'))).toEqual({
      nodeErrors: {},
      generalErrors: [],
    });
    expect(extractWorkflowValidationErrors(new AxiosError('Network Error', 'ERR_NETWORK'))).toEqual({
      nodeErrors: {},
      generalErrors: [],
    });
    expect(
      extractWorkflowValidationErrors(
        apiError(409, { code: 'VERSION_CONFLICT', message: 'Workflow version conflict.' }),
      ),
    ).toEqual({ nodeErrors: {}, generalErrors: [] });
    expect(
      extractWorkflowValidationErrors(
        apiError(422, {
          code: 'WORKFLOW_INVALID',
          message: 'Workflow definition failed validation.',
          details: 'not-an-array',
        }),
      ),
    ).toEqual({ nodeErrors: {}, generalErrors: [] });
    expect(
      extractWorkflowValidationErrors(
        apiError(400, {
          code: 'VALIDATION_FAILED',
          message: 'Request validation failed.',
          details: [{ field: 'definition', message: "node 'log_1': lowercase code - bad" }],
        }),
      ),
    ).toEqual({
      nodeErrors: {},
      generalErrors: ["node 'log_1': lowercase code - bad"],
    });
  });
});
