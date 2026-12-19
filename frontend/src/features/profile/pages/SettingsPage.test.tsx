import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '../../../lib/apiClient';
import { useAuthStore } from '../../../stores/authStore';
import {
  TEST_USER,
  apiError,
  authenticate,
  axiosResponse,
  renderAppAt,
  resetAuthState,
  userEnvelope,
} from '../../../test/testUtils';

function fillPasswordForm(values: {
  currentPassword: string;
  newPassword: string;
  confirmNewPassword: string;
}) {
  fireEvent.change(screen.getByLabelText('Current password'), {
    target: { value: values.currentPassword },
  });
  fireEvent.change(screen.getByLabelText('New password'), {
    target: { value: values.newPassword },
  });
  fireEvent.change(screen.getByLabelText('Confirm new password'), {
    target: { value: values.confirmNewPassword },
  });
}

describe('SettingsPage', () => {
  beforeEach(() => {
    resetAuthState();
    authenticate();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    resetAuthState();
  });

  it('validates the profile name before calling the API', async () => {
    const putSpy = vi.spyOn(apiClient, 'put');
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Full name'), { target: { value: ' A ' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));

    expect(
      await screen.findByText('Full name must be between 2 and 120 characters.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Please fix the highlighted fields and try again.',
    );
    expect(putSpy).not.toHaveBeenCalled();
    expect(useAuthStore.getState().user).toEqual(TEST_USER);
  });

  it('updates the profile, trims the name, and refreshes the session user', async () => {
    const updatedUser = { ...TEST_USER, fullName: 'Asha K.' };
    const putSpy = vi
      .spyOn(apiClient, 'put')
      .mockResolvedValueOnce(axiosResponse(userEnvelope(updatedUser)));
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Full name'), {
      target: { value: '  Asha K.  ' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));

    expect(await screen.findByText('Profile updated.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledWith('/users/me', { fullName: 'Asha K.' });
    expect(useAuthStore.getState().user).toEqual(updatedUser);
    expect(screen.getByLabelText('Full name')).toHaveValue('Asha K.');
    expect(screen.getAllByText('Asha K.').length).toBeGreaterThan(0);
    expect(screen.getAllByText('asha@example.com').length).toBeGreaterThan(0);
  });

  it('shows backend field validation errors for profile updates', async () => {
    vi.spyOn(apiClient, 'put').mockRejectedValueOnce(
      apiError(400, {
        code: 'VALIDATION_FAILED',
        message: 'Request validation failed.',
        details: [{ field: 'fullName', message: 'must be between 2 and 120 characters' }],
      }),
    );
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Full name'), { target: { value: 'Asha K.' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));

    expect(await screen.findByText('Must be between 2 and 120 characters')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Please check the highlighted fields and try again.',
    );
    expect(useAuthStore.getState().user).toEqual(TEST_USER);
  });

  it('validates the password-change form locally', async () => {
    const putSpy = vi.spyOn(apiClient, 'put');
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Change password' }));

    expect(await screen.findByText('Current password is required.')).toBeInTheDocument();
    expect(screen.getByText('New password is required.')).toBeInTheDocument();
    expect(screen.getByText('Confirm your new password.')).toBeInTheDocument();
    expect(putSpy).not.toHaveBeenCalled();

    fillPasswordForm({
      currentPassword: 'S3cure-Passw0rd!',
      newPassword: 'short',
      confirmNewPassword: 'different',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Change password' }));

    expect(await screen.findByText('Password must be at least 10 characters.')).toBeInTheDocument();
    expect(screen.getByText('Passwords do not match.')).toBeInTheDocument();
    expect(putSpy).not.toHaveBeenCalled();
  });

  it('shows an inline error when the current password is wrong', async () => {
    const putSpy = vi.spyOn(apiClient, 'put').mockRejectedValueOnce(
      apiError(400, {
        code: 'CURRENT_PASSWORD_INCORRECT',
        message: 'Current password is incorrect.',
      }),
    );
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fillPasswordForm({
      currentPassword: 'Wr0ng-Current-Pass1',
      newPassword: 'N3w-Secure-Passw0rd!',
      confirmNewPassword: 'N3w-Secure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Change password' }));

    await waitFor(() => {
      expect(putSpy).toHaveBeenCalledWith('/users/me/password', {
        currentPassword: 'Wr0ng-Current-Pass1',
        newPassword: 'N3w-Secure-Passw0rd!',
      });
    });
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Your current password is incorrect.',
    );
    expect(screen.getAllByText('Your current password is incorrect.')).toHaveLength(2);
    expect(screen.getByLabelText('Current password')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('New password')).not.toHaveAttribute('aria-invalid');
    expect(screen.queryByText('Password changed successfully.')).not.toBeInTheDocument();
  });

  it('changes the password, clears the fields, and confirms success', async () => {
    const putSpy = vi
      .spyOn(apiClient, 'put')
      .mockResolvedValueOnce(axiosResponse(undefined, 204));
    renderAppAt('/settings');

    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeInTheDocument();
    fillPasswordForm({
      currentPassword: 'S3cure-Passw0rd!',
      newPassword: 'N3w-Secure-Passw0rd!',
      confirmNewPassword: 'N3w-Secure-Passw0rd!',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Change password' }));

    expect(await screen.findByText('Password changed successfully.')).toBeInTheDocument();
    expect(putSpy).toHaveBeenCalledWith('/users/me/password', {
      currentPassword: 'S3cure-Passw0rd!',
      newPassword: 'N3w-Secure-Passw0rd!',
    });
    expect(screen.getByLabelText('Current password')).toHaveValue('');
    expect(screen.getByLabelText('New password')).toHaveValue('');
    expect(screen.getByLabelText('Confirm new password')).toHaveValue('');
    expect(useAuthStore.getState().user).toEqual(TEST_USER);
  });
});
