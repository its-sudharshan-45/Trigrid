import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useAuthStore } from '../stores/authStore';
import { apiClient } from './apiClient';
import {
  TEST_TOKEN,
  TEST_USER,
  apiError,
  authenticate,
  axiosResponse,
  resetAuthState,
} from '../test/testUtils';

const originalAdapter = apiClient.defaults.adapter;

function useAdapter(adapter: AxiosAdapter) {
  apiClient.defaults.adapter = adapter;
}

describe('apiClient', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    apiClient.defaults.adapter = originalAdapter;
    resetAuthState();
  });

  it('attaches the in-memory access token as a Bearer header', async () => {
    authenticate();
    let seenConfig: InternalAxiosRequestConfig | undefined;
    useAdapter(async (config) => {
      seenConfig = config;
      return axiosResponse({ success: true, data: {} });
    });

    await apiClient.get('/auth/me');

    expect(seenConfig?.headers.get('Authorization')).toBe(`Bearer ${TEST_TOKEN}`);
    expect(seenConfig?.baseURL).toBe('http://localhost:8080/api');
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('does not attach an Authorization header without a token', async () => {
    let seenConfig: InternalAxiosRequestConfig | undefined;
    useAdapter(async (config) => {
      seenConfig = config;
      return axiosResponse({ success: true, data: {} });
    });

    await apiClient.get('/auth/me');

    expect(seenConfig?.headers.get('Authorization')).toBeUndefined();
  });

  it('clears the session when the API returns 401', async () => {
    authenticate();
    const unauthorized = apiError(401, {
      code: 'TOKEN_INVALID',
      message: 'Access token is invalid.',
    });
    useAdapter(async () => {
      throw unauthorized;
    });

    await expect(apiClient.get('/auth/me')).rejects.toBe(unauthorized);

    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(useAuthStore.getState().user).toBeNull();
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('keeps the session on non-401 failures and rethrows the original error', async () => {
    authenticate();
    const serverError = apiError(500, {
      code: 'INTERNAL_ERROR',
      message: 'An unexpected error occurred.',
    });
    useAdapter(async () => {
      throw serverError;
    });

    await expect(apiClient.put('/users/me', { fullName: 'Asha K.' })).rejects.toBe(serverError);

    expect(useAuthStore.getState().accessToken).toBe(TEST_TOKEN);
    expect(useAuthStore.getState().user).toEqual(TEST_USER);
  });

  it('does not store session data in browser storage', () => {
    useAuthStore.getState().setSession(TEST_TOKEN, TEST_USER);

    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
    expect(document.cookie).not.toContain(TEST_TOKEN);

    useAuthStore.getState().clearSession();
    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(useAuthStore.getState().user).toBeNull();
  });
});
