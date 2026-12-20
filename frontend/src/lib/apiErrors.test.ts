import { AxiosError, AxiosHeaders } from 'axios';
import type { AxiosResponse } from 'axios';
import { describe, expect, it } from 'vitest';
import { extractApiError } from './apiErrors';

function axiosErrorWith(status: number, data: unknown): AxiosError {
  const response = {
    data,
    status,
    statusText: 'Error',
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
  } as AxiosResponse;
  return new AxiosError('Request failed', 'ERR_BAD_REQUEST', undefined, undefined, response);
}

describe('extractApiError', () => {
  it('maps backend error codes to readable messages and keeps trace ids', () => {
    const error = extractApiError(
      axiosErrorWith(401, {
        success: false,
        error: {
          code: 'INVALID_CREDENTIALS',
          message: 'Invalid email or password.',
          traceId: 'trace-123',
        },
      }),
    );
    expect(error).toEqual({
      code: 'INVALID_CREDENTIALS',
      message: 'Email or password is incorrect.',
      fieldErrors: {},
      traceId: 'trace-123',
      status: 401,
    });
  });

  it('extracts validation field errors with readable capitalisation', () => {
    const error = extractApiError(
      axiosErrorWith(400, {
        success: false,
        error: {
          code: 'VALIDATION_FAILED',
          message: 'Request validation failed.',
          details: [
            { field: 'email', message: 'must be a valid email address' },
            { field: 'password', message: 'must be at least 10 characters' },
            { field: 'password', message: 'ignored duplicate' },
          ],
          traceId: 'trace-456',
        },
      }),
    );
    expect(error.code).toBe('VALIDATION_FAILED');
    expect(error.message).toBe('Please check the highlighted fields and try again.');
    expect(error.fieldErrors).toEqual({
      email: 'Must be a valid email address',
      password: 'Must be at least 10 characters',
    });
  });

  it('explains duplicate registration and incorrect current password', () => {
    expect(
      extractApiError(
        axiosErrorWith(409, {
          success: false,
          error: { code: 'EMAIL_ALREADY_REGISTERED', message: 'Email is already registered.' },
        }),
      ).message,
    ).toBe('An account with this email already exists. Try signing in instead.');

    expect(
      extractApiError(
        axiosErrorWith(400, {
          success: false,
          error: { code: 'CURRENT_PASSWORD_INCORRECT', message: 'Current password is incorrect.' },
        }),
      ).message,
    ).toBe('Your current password is incorrect.');
  });

  it('explains workflow conflicts and missing workflows', () => {
    expect(
      extractApiError(
        axiosErrorWith(409, {
          success: false,
          error: { code: 'WORKFLOW_NAME_TAKEN', message: 'Workflow name is already in use.' },
        }),
      ).message,
    ).toBe('A workflow with this name already exists.');

    expect(
      extractApiError(
        axiosErrorWith(404, {
          success: false,
          error: { code: 'WORKFLOW_NOT_FOUND', message: 'Workflow not found.' },
        }),
      ).message,
    ).toBe('This workflow could not be found. It may have been deleted.');

    expect(
      extractApiError(
        axiosErrorWith(409, {
          success: false,
          error: { code: 'VERSION_CONFLICT', message: 'Workflow version conflict.' },
        }),
      ).message,
    ).toBe('This workflow changed while you were editing. Reload and try again.');
  });

  it('handles network failures and unknown payloads without leaking raw details', () => {
    const network = extractApiError(new AxiosError('Network Error', 'ERR_NETWORK'));
    expect(network.code).toBe('NETWORK_ERROR');
    expect(network.message).toContain('Unable to reach the server');

    const unstructured = extractApiError(
      axiosErrorWith(500, { message: 'java.lang.IllegalStateException: secret stack' }),
    );
    expect(unstructured.code).toBe('UNEXPECTED_ERROR');
    expect(unstructured.message).toBe('Something went wrong. Please try again.');
    expect(JSON.stringify(unstructured)).not.toContain('Exception');
  });
});
