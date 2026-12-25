import { useState } from 'react';
import type { ChangeEvent, FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import type { FieldErrors } from '../../../lib/apiErrors';
import { loginFormSchema, zodFieldErrors } from '../../../lib/validation';
import type { LoginFormValues } from '../../../lib/validation';
import { resolvePostLoginDestination } from '../../../lib/navigation';
import { useAuthStore } from '../../../stores/authStore';
import { loginAccount } from '../api/authApi';
import { AuthCard } from '../components/AuthCard';
import { GoogleSignInButton } from '../components/GoogleSignInButton';

type LoginLocationState = {
  from?: unknown;
  registered?: unknown;
  email?: unknown;
} | null;

export function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const locationState = location.state as LoginLocationState;
  const setSession = useAuthStore((state) => state.setSession);

  const registeredEmail = typeof locationState?.email === 'string' ? locationState.email : '';
  const [values, setValues] = useState<LoginFormValues>({ email: registeredEmail, password: '' });
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const registrationNotice =
    locationState?.registered === true
      ? 'Account created successfully. Sign in to continue.'
      : null;

  function handleChange(field: keyof LoginFormValues) {
    return (event: ChangeEvent<HTMLInputElement>) => {
      const value = event.target.value;
      setValues((previous) => ({ ...previous, [field]: value }));
      setFieldErrors((previous) => {
        if (previous[field] === undefined) {
          return previous;
        }
        const next = { ...previous };
        delete next[field];
        return next;
      });
    };
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting) {
      return;
    }

    const parsed = loginFormSchema.safeParse(values);
    if (!parsed.success) {
      setFieldErrors(zodFieldErrors(parsed.error));
      setFormError('Please fix the highlighted fields and try again.');
      return;
    }

    setFieldErrors({});
    setFormError(null);
    setSubmitting(true);
    try {
      const result = await loginAccount(parsed.data);
      setSession(result.accessToken, result.user);
      navigate(resolvePostLoginDestination(locationState?.from), { replace: true });
    } catch (error) {
      const apiError = extractApiError(error);
      setFieldErrors(apiError.fieldErrors);
      setFormError(apiError.message);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthCard
      title="Sign in to Trigrid"
      subtitle="Use your email and password to open your workspace."
      footer={
        <p className="text-slate-400">
          New to Trigrid?{' '}
          <Link to="/register" className="font-medium text-cyan-400 hover:text-cyan-300">
            Create an account
          </Link>
        </p>
      }
    >
      <div className="space-y-5">
        <GoogleSignInButton />
        <form onSubmit={handleSubmit} noValidate className="space-y-5">
        {registrationNotice !== null ? <Alert tone="success">{registrationNotice}</Alert> : null}
        {formError !== null ? <Alert tone="error">{formError}</Alert> : null}

        <TextField
          label="Email"
          name="email"
          type="email"
          autoComplete="email"
          placeholder="you@example.com"
          value={values.email}
          onChange={handleChange('email')}
          error={fieldErrors.email}
        />
        <TextField
          label="Password"
          name="password"
          type="password"
          autoComplete="current-password"
          placeholder="Enter your password"
          value={values.password}
          onChange={handleChange('password')}
          error={fieldErrors.password}
        />

        <Button type="submit" fullWidth disabled={submitting}>
          {submitting ? 'Signing in…' : 'Sign in'}
        </Button>
        </form>
      </div>
    </AuthCard>
  );
}
