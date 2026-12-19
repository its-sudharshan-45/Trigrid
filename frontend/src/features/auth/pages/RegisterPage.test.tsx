import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { useAuthStore } from '../../../stores/authStore';
import {
  TEST_USER,
  apiError,
  axiosResponse,
  currentPath,
  renderAppAt,
  resetAuthState,
} from '../../../test/testUtils';

function fillRegistrationForm(values: {
  fullName: string;
  email: string;
  password: string;
  confirmPassword: string;
}) {
  fireEvent.change(screen.getByLabelText('Full name'), { target: { value: values.fullName } });
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: values.email } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: values.password } });
  fireEvent.change(screen.getByLabelText('Confirm password'), {
    target: { value: values.confirmPassword },
  });
}

describe('RegisterPage', () => {
  beforeEach(() => {
    resetAuthState();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('shows client validation errors and skips the API for invalid input', async () => {
    const postSpy = vi.spyOn(apiClient, 'post');
    renderAppAt('/register');

    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByText('Full name must be between 2 and 120 characters.')).toBeInTheDocument();
    expect(screen.getByText('Email is required.')).toBeInTheDocument();
    expect(screen.getByText('Password is required.')).toBeInTheDocument();
    expect(screen.getByText('Confirm your password.')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Please fix the highlighted fields and try again.',
    );
    expect(postSpy).not.toHaveBeenCalled();

    fillRegistrationForm({
      fullName: 'A',
      email: 'not-an-email',
      password: 'short',
      confirmPassword: 'different',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByText('Enter a valid email address.')).toBeInTheDocument();
    expect(screen.getByText('Password must be at least 10 characters.')).toBeInTheDocument();
    expect(screen.getByText('Passwords do not match.')).toBeInTheDocument();
    expect(postSpy).not.toHaveBeenCalled();
  });

  it('rejects a password equal to the email before submitting', async () => {
    const postSpy = vi.spyOn(apiClient, 'post');
    renderAppAt('/register');

    fillRegistrationForm({
      fullName: 'Asha Kumar',
      email: 'asha1@example.com',
      password: 'Asha1@Example.com',
      confirmPassword: 'Asha1@Example.com',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByText('Password must not be the same as your email.')).toBeInTheDocument();
    expect(postSpy).not.toHaveBeenCalled();
  });

  it('registers with normalized input and returns to login with a notice', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValueOnce(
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
    renderAppAt('/register');

    fillRegistrationForm({
      fullName: '  Asha Kumar  ',
      email: '  Asha@Example.COM ',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByRole('heading', { name: 'Sign in to Trigrid' })).toBeInTheDocument();
    expect(postSpy).toHaveBeenCalledWith('/auth/register', {
      email: 'asha@example.com',
      fullName: 'Asha Kumar',
      password: 'S3cure-Passw0rd!',
    });
    expect(currentPath()).toBe('/login');
    expect(screen.getByText('Account created successfully. Sign in to continue.')).toBeInTheDocument();
    expect(screen.getByLabelText('Email')).toHaveValue('asha@example.com');
    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(useAuthStore.getState().user).toBeNull();
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('shows a readable duplicate-email error and stays on the form', async () => {
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(409, {
        code: 'EMAIL_ALREADY_REGISTERED',
        message: 'Email is already registered.',
      }),
    );
    renderAppAt('/register');

    fillRegistrationForm({
      fullName: 'Asha Kumar',
      email: 'asha@example.com',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'An account with this email already exists. Try signing in instead.',
    );
    expect(screen.queryByText(/Email is already registered\./)).not.toBeInTheDocument();
    expect(currentPath()).toBe('/register');
    expect(screen.getByRole('button', { name: 'Create account' })).not.toBeDisabled();
  });

  it('maps backend validation details to inline field errors', async () => {
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(400, {
        code: 'VALIDATION_FAILED',
        message: 'Request validation failed.',
        details: [{ field: 'email', message: 'must be a valid email address' }],
      }),
    );
    renderAppAt('/register');

    fillRegistrationForm({
      fullName: 'Asha Kumar',
      email: 'asha@example.com',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByText('Must be a valid email address')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Please check the highlighted fields and try again.',
    );
    await waitFor(() => {
      expect(screen.getByLabelText('Email')).toHaveAttribute('aria-invalid', 'true');
    });
  });

  it('shows a friendly network error without technical details', async () => {
    vi.spyOn(apiClient, 'post').mockRejectedValueOnce(
      apiError(500, { code: 'INTERNAL_ERROR', message: 'An unexpected error occurred.' }),
    );
    renderAppAt('/register');

    fillRegistrationForm({
      fullName: 'Asha Kumar',
      email: 'asha@example.com',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Something went wrong. Please try again.',
    );
    expect(screen.queryByText(/unexpected error occurred/i)).not.toBeInTheDocument();
  });
});
