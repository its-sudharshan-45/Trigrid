import { useState } from 'react';
import type { ChangeEvent, FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Alert } from '../../../components/ui/Alert';
import { Button } from '../../../components/ui/Button';
import { TextField } from '../../../components/ui/TextField';
import { extractApiError } from '../../../lib/apiErrors';
import type { FieldErrors } from '../../../lib/apiErrors';
import { registerFormSchema, zodFieldErrors } from '../../../lib/validation';
import type { RegisterFormValues } from '../../../lib/validation';
import { registerAccount } from '../api/authApi';
import { AuthCard } from '../components/AuthCard';
import { GoogleSignInButton } from '../components/GoogleSignInButton';

const INITIAL_VALUES: RegisterFormValues = {
  email: '',
  fullName: '',
  password: '',
  confirmPassword: '',
};

export function RegisterPage() {
  const navigate = useNavigate();
  const [values, setValues] = useState<RegisterFormValues>(INITIAL_VALUES);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  function handleChange(field: keyof RegisterFormValues) {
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

    const parsed = registerFormSchema.safeParse(values);
    if (!parsed.success) {
      setFieldErrors(zodFieldErrors(parsed.error));
      setFormError('Please fix the highlighted fields and try again.');
      return;
    }

    setFieldErrors({});
    setFormError(null);
    setSubmitting(true);
    try {
      await registerAccount({
        email: parsed.data.email,
        password: parsed.data.password,
        fullName: parsed.data.fullName,
      });
      navigate('/login', {
        replace: true,
        state: { registered: true, email: parsed.data.email },
      });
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
      title="Create your Trigrid account"
      subtitle="Start automating your workflows in a few seconds."
      footer={
        <p className="text-slate-400">
          Already have an account?{' '}
          <Link to="/login" className="font-medium text-cyan-400 hover:text-cyan-300">
            Sign in
          </Link>
        </p>
      }
    >
      <div className="space-y-5">
        <GoogleSignInButton />
        <form onSubmit={handleSubmit} noValidate className="space-y-5">
        {formError !== null ? <Alert tone="error">{formError}</Alert> : null}

        <TextField
          label="Full name"
          name="fullName"
          type="text"
          autoComplete="name"
          placeholder="Asha Kumar"
          value={values.fullName}
          onChange={handleChange('fullName')}
          error={fieldErrors.fullName}
        />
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
          autoComplete="new-password"
          placeholder="Create a strong password"
          hint="10–72 characters, including at least one letter and one digit."
          value={values.password}
          onChange={handleChange('password')}
          error={fieldErrors.password}
        />
        <TextField
          label="Confirm password"
          name="confirmPassword"
          type="password"
          autoComplete="new-password"
          placeholder="Re-enter your password"
          value={values.confirmPassword}
          onChange={handleChange('confirmPassword')}
          error={fieldErrors.confirmPassword}
        />

        <Button type="submit" fullWidth disabled={submitting}>
          {submitting ? 'Creating account…' : 'Create account'}
        </Button>
        </form>
      </div>
    </AuthCard>
  );
}
