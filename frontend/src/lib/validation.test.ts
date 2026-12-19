import { describe, expect, it } from 'vitest';
import {
  createChangePasswordSchema,
  loginFormSchema,
  passwordPolicyIssues,
  profileFormSchema,
  registerFormSchema,
  zodFieldErrors,
} from './validation';

describe('passwordPolicyIssues', () => {
  it('accepts a valid password and rejects each broken rule', () => {
    expect(passwordPolicyIssues('S3cure-Passw0rd!', 'asha@example.com')).toEqual([]);
    expect(passwordPolicyIssues('short1', 'asha@example.com')).toContain(
      'Password must be at least 10 characters.',
    );
    expect(passwordPolicyIssues('onlyletters', 'asha@example.com')).toContain(
      'Password must contain at least one digit.',
    );
    expect(passwordPolicyIssues('1234567890', 'asha@example.com')).toContain(
      'Password must contain at least one letter.',
    );
    expect(passwordPolicyIssues('Asha1@Example.com', 'asha1@example.com')).toContain(
      'Password must not be the same as your email.',
    );
  });

  it('rejects passwords over 72 characters or over 72 UTF-8 bytes', () => {
    expect(passwordPolicyIssues(`a1${'x'.repeat(71)}`, 'asha@example.com')).toContain(
      'Password must be at most 72 characters.',
    );
    const multiByte = `${'é'.repeat(37)}a1`;
    expect(multiByte.length).toBeLessThan(72);
    expect(passwordPolicyIssues(multiByte, 'asha@example.com')).toContain(
      'Password must be at most 72 characters.',
    );
  });
});

describe('form schemas', () => {
  it('validates and normalises registration input', () => {
    const valid = registerFormSchema.safeParse({
      email: '  Asha@Example.COM ',
      fullName: '  Asha Kumar  ',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd!',
    });
    expect(valid.success).toBe(true);
    if (valid.success) {
      expect(valid.data.email).toBe('asha@example.com');
      expect(valid.data.fullName).toBe('Asha Kumar');
    }

    const invalid = registerFormSchema.safeParse({
      email: 'not-an-email',
      fullName: 'A',
      password: 'short',
      confirmPassword: 'different',
    });
    expect(invalid.success).toBe(false);
    if (!invalid.success) {
      const errors = zodFieldErrors(invalid.error);
      expect(errors.email).toBe('Enter a valid email address.');
      expect(errors.fullName).toBe('Full name must be between 2 and 120 characters.');
      expect(errors.password).toBe('Password must be at least 10 characters.');
      expect(errors.confirmPassword).toBe('Passwords do not match.');
    }
  });

  it('requires confirmation to match', () => {
    const parsed = registerFormSchema.safeParse({
      email: 'asha@example.com',
      fullName: 'Asha Kumar',
      password: 'S3cure-Passw0rd!',
      confirmPassword: 'S3cure-Passw0rd?',
    });
    expect(parsed.success).toBe(false);
    if (!parsed.success) {
      expect(zodFieldErrors(parsed.error).confirmPassword).toBe('Passwords do not match.');
    }
  });

  it('validates login input without imposing password policy on existing accounts', () => {
    expect(loginFormSchema.safeParse({ email: 'ASHA@example.com ', password: 'old' }).success).toBe(
      true,
    );
    const invalid = loginFormSchema.safeParse({ email: 'bad', password: '' });
    expect(invalid.success).toBe(false);
    if (!invalid.success) {
      const errors = zodFieldErrors(invalid.error);
      expect(errors.email).toBe('Enter a valid email address.');
      expect(errors.password).toBe('Password is required.');
    }
  });

  it('validates profile and password-change forms', () => {
    expect(profileFormSchema.safeParse({ fullName: '  Asha K. ' })).toMatchObject({
      success: true,
      data: { fullName: 'Asha K.' },
    });
    expect(profileFormSchema.safeParse({ fullName: ' A ' }).success).toBe(false);

    const schema = createChangePasswordSchema('asha@example.com');
    const invalid = schema.safeParse({
      currentPassword: '',
      newPassword: 'short',
      confirmNewPassword: 'mismatch',
    });
    expect(invalid.success).toBe(false);
    if (!invalid.success) {
      const errors = zodFieldErrors(invalid.error);
      expect(errors.currentPassword).toBe('Current password is required.');
      expect(errors.newPassword).toBe('Password must be at least 10 characters.');
      expect(errors.confirmNewPassword).toBe('Passwords do not match.');
    }

    const equalsEmail = schema.safeParse({
      currentPassword: 'S3cure-Passw0rd!',
      newPassword: 'asha@example.com',
      confirmNewPassword: 'asha@example.com',
    });
    expect(equalsEmail.success).toBe(false);
    if (!equalsEmail.success) {
      expect(zodFieldErrors(equalsEmail.error).newPassword).toContain(
        'Password must contain at least one digit.',
      );
    }
  });
});
