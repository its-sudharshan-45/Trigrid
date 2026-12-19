import { useState } from 'react';
import type { ChangeEvent, FormEvent } from 'react';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import type { FieldErrors } from '../../../lib/apiErrors';
import {
  createChangePasswordSchema,
  profileFormSchema,
  zodFieldErrors,
} from '../../../lib/validation';
import type { ChangePasswordFormValues, ProfileFormValues } from '../../../lib/validation';
import { useAuthStore } from '../../../stores/authStore';
import { changeAccountPassword, updateAccountProfile } from '../../auth/api/authApi';

const INITIAL_PASSWORD_VALUES: ChangePasswordFormValues = {
  currentPassword: '',
  newPassword: '',
  confirmNewPassword: '',
};

export function SettingsPage() {
  const user = useAuthStore((state) => state.user);
  const updateUser = useAuthStore((state) => state.updateUser);
  const email = user?.email ?? '';

  const [profileValues, setProfileValues] = useState<ProfileFormValues>({
    fullName: user?.fullName ?? '',
  });
  const [profileErrors, setProfileErrors] = useState<FieldErrors>({});
  const [profileFormError, setProfileFormError] = useState<string | null>(null);
  const [profileSuccess, setProfileSuccess] = useState<string | null>(null);
  const [savingProfile, setSavingProfile] = useState(false);

  const [passwordValues, setPasswordValues] =
    useState<ChangePasswordFormValues>(INITIAL_PASSWORD_VALUES);
  const [passwordErrors, setPasswordErrors] = useState<FieldErrors>({});
  const [passwordFormError, setPasswordFormError] = useState<string | null>(null);
  const [passwordSuccess, setPasswordSuccess] = useState<string | null>(null);
  const [changingPassword, setChangingPassword] = useState(false);

  function handleProfileChange(event: ChangeEvent<HTMLInputElement>) {
    const value = event.target.value;
    setProfileValues({ fullName: value });
    setProfileErrors((previous) => {
      if (previous.fullName === undefined) {
        return previous;
      }
      const next = { ...previous };
      delete next.fullName;
      return next;
    });
  }

  function handlePasswordChange(field: keyof ChangePasswordFormValues) {
    return (event: ChangeEvent<HTMLInputElement>) => {
      const value = event.target.value;
      setPasswordValues((previous) => ({ ...previous, [field]: value }));
      setPasswordErrors((previous) => {
        if (previous[field] === undefined) {
          return previous;
        }
        const next = { ...previous };
        delete next[field];
        return next;
      });
    };
  }

  async function handleProfileSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (savingProfile) {
      return;
    }

    setProfileSuccess(null);
    const parsed = profileFormSchema.safeParse(profileValues);
    if (!parsed.success) {
      setProfileErrors(zodFieldErrors(parsed.error));
      setProfileFormError('Please fix the highlighted fields and try again.');
      return;
    }

    setProfileErrors({});
    setProfileFormError(null);
    setSavingProfile(true);
    try {
      const updatedUser = await updateAccountProfile({ fullName: parsed.data.fullName });
      updateUser(updatedUser);
      setProfileValues({ fullName: updatedUser.fullName });
      setProfileSuccess('Profile updated.');
    } catch (error) {
      const apiError = extractApiError(error);
      setProfileErrors(apiError.fieldErrors);
      setProfileFormError(apiError.message);
    } finally {
      setSavingProfile(false);
    }
  }

  async function handlePasswordSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (changingPassword) {
      return;
    }

    setPasswordSuccess(null);
    const parsed = createChangePasswordSchema(email).safeParse(passwordValues);
    if (!parsed.success) {
      setPasswordErrors(zodFieldErrors(parsed.error));
      setPasswordFormError('Please fix the highlighted fields and try again.');
      return;
    }

    setPasswordErrors({});
    setPasswordFormError(null);
    setChangingPassword(true);
    try {
      await changeAccountPassword({
        currentPassword: parsed.data.currentPassword,
        newPassword: parsed.data.newPassword,
      });
      setPasswordValues(INITIAL_PASSWORD_VALUES);
      setPasswordSuccess('Password changed successfully.');
    } catch (error) {
      const apiError = extractApiError(error);
      const nextFieldErrors = { ...apiError.fieldErrors };
      if (apiError.code === 'CURRENT_PASSWORD_INCORRECT') {
        nextFieldErrors.currentPassword = apiError.message;
      }
      setPasswordErrors(nextFieldErrors);
      setPasswordFormError(apiError.message);
    } finally {
      setChangingPassword(false);
    }
  }

  return (
    <div className="space-y-8">
      <header>
        <p className="text-xs font-semibold uppercase tracking-[0.2em] text-cyan-400">Account</p>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight text-white sm:text-3xl">
          Settings
        </h1>
        <p className="mt-2 text-sm text-slate-400">
          Manage your profile details and keep your account secure.
        </p>
      </header>

      <section
        aria-labelledby="profile-heading"
        className="max-w-2xl rounded-2xl border border-slate-800 bg-slate-900/60 p-6"
      >
        <h2 id="profile-heading" className="text-lg font-semibold text-white">
          Profile
        </h2>
        <p className="mt-1 text-sm text-slate-400">
          Update the name shown in your workspace. Your email address is used to sign in.
        </p>

        <form onSubmit={handleProfileSubmit} noValidate className="mt-5 space-y-5">
          {profileSuccess !== null ? <Alert tone="success">{profileSuccess}</Alert> : null}
          {profileFormError !== null ? <Alert tone="error">{profileFormError}</Alert> : null}

          <div className="space-y-1.5">
            <p className="text-sm font-medium text-slate-200">Email</p>
            <p className="rounded-lg border border-slate-800 bg-slate-950/60 px-3.5 py-2.5 text-sm text-slate-400">
              {email}
            </p>
          </div>

          <TextField
            label="Full name"
            name="fullName"
            type="text"
            autoComplete="name"
            value={profileValues.fullName}
            onChange={handleProfileChange}
            error={profileErrors.fullName}
          />

          <Button type="submit" disabled={savingProfile}>
            {savingProfile ? 'Saving…' : 'Save profile'}
          </Button>
        </form>
      </section>

      <section
        aria-labelledby="password-heading"
        className="max-w-2xl rounded-2xl border border-slate-800 bg-slate-900/60 p-6"
      >
        <h2 id="password-heading" className="text-lg font-semibold text-white">
          Change password
        </h2>
        <p className="mt-1 text-sm text-slate-400">
          Confirm your current password before choosing a new one.
        </p>

        <form onSubmit={handlePasswordSubmit} noValidate className="mt-5 space-y-5">
          {passwordSuccess !== null ? <Alert tone="success">{passwordSuccess}</Alert> : null}
          {passwordFormError !== null ? <Alert tone="error">{passwordFormError}</Alert> : null}

          <TextField
            label="Current password"
            name="currentPassword"
            type="password"
            autoComplete="current-password"
            value={passwordValues.currentPassword}
            onChange={handlePasswordChange('currentPassword')}
            error={passwordErrors.currentPassword}
          />
          <TextField
            label="New password"
            name="newPassword"
            type="password"
            autoComplete="new-password"
            hint="10–72 characters, including at least one letter and one digit."
            value={passwordValues.newPassword}
            onChange={handlePasswordChange('newPassword')}
            error={passwordErrors.newPassword}
          />
          <TextField
            label="Confirm new password"
            name="confirmNewPassword"
            type="password"
            autoComplete="new-password"
            value={passwordValues.confirmNewPassword}
            onChange={handlePasswordChange('confirmNewPassword')}
            error={passwordErrors.confirmNewPassword}
          />

          <Button type="submit" disabled={changingPassword}>
            {changingPassword ? 'Changing…' : 'Change password'}
          </Button>
        </form>
      </section>
    </div>
  );
}
