import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { useAuthStore } from '../../../stores/authStore';
import {
  TEST_TOKEN,
  TEST_USER,
  apiError,
  axiosResponse,
  currentPath,
  loginEnvelope,
  renderAppAt,
  resetAuthState,
} from '../../../test/testUtils';

describe('LoginPage', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('shows validation messages and does not call the API for empty or invalid input', async () => {
    const postSpy = vi.spyOn(apiClient, 'post');
    renderAppAt('/login');

    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByText('Email is required.')).toBeInTheDocument();
    expect(screen.getByText('Password is required.')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Please fix the highlighted fields');
    expect(postSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'not-an-email' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'S3cure-Passw0rd!' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByText('Enter a valid email address.')).toBeInTheDocument();
    expect(postSpy).not.toHaveBeenCalled();
  });

  it('logs in, stores the session in memory, and navigates to the dashboard', async () => {
    const postSpy = vi
      .spyOn(apiClient, 'post')
      .mockResolvedValueOnce(axiosResponse(loginEnvelope()));
    renderAppAt('/login');

    fireEvent.change(screen.getByLabelText('Email'), { target: { value: '  ASHA@Example.com ' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'S3cure-Passw0rd!' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(postSpy).toHaveBeenCalledWith('/auth/login', {
      email: 'asha@example.com',
      password: 'S3cure-Passw0rd!',
    });
    expect(currentPath()).toBe('/dashboard');
    expect(useAuthStore.getState()).toMatchObject({
      accessToken: TEST_TOKEN,
      user: TEST_USER,
    });
    expect(screen.getAllByText('Asha Kumar').length).toBeGreaterThan(0);
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('shows a readable generic error when credentials are rejected', async () => {
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(401, {
        code: 'INVALID_CREDENTIALS',
        message: 'Invalid email or password.',
      }),
    );
    renderAppAt('/login');

    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'asha@example.com' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'Wrong-Password1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.');
    expect(screen.getByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(useAuthStore.getState().user).toBeNull();
    expect(screen.queryByText(/invalid email or password\./i)).not.toBeInTheDocument();
  });

  it('returns to the originally requested protected page after login', async () => {
    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(axiosResponse(loginEnvelope()));
    renderAppAt('/settings');

    expect(
      await screen.findByRole('heading', { name: 'Sign in to Trigrid' }),
    ).toBeInTheDocument();
    expect(currentPath()).toBe('/login');

    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'asha@example.com' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'S3cure-Passw0rd!' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    expect(currentPath()).toBe('/settings');
  });

  it('shows the registration success notice and prefills the email', async () => {
    renderAppAt('/register');
    vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
      axiosResponse(
        {
          success: true,
          data: {
            ...TEST_USER,
            createdAt: '2026-12-19T10:00:00Z',
          },
          timestamp: '2026-12-19T10:00:00Z',
        },
        201,
      ),
    );

    fireEvent.change(screen.getByLabelText('Full name'), { target: { value: 'Asha Kumar' } });
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'asha@example.com' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'S3cure-Passw0rd!' } });
    fireEvent.change(screen.getByLabelText('Confirm password'), {
      target: { value: 'S3cure-Passw0rd!' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(
      await screen.findByRole('heading', { name: 'Sign in to Trigrid' }),
    ).toBeInTheDocument();
    expect(await screen.findByText('Account created successfully. Sign in to continue.')).toBeInTheDocument();
    expect(screen.getByLabelText('Email')).toHaveValue('asha@example.com');
  });
});
