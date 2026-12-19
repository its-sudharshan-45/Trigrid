import { z } from 'zod';

export const PASSWORD_MIN_LENGTH = 10;
export const PASSWORD_MAX_LENGTH = 72;

export const emailSchema = z
  .string()
  .trim()
  .toLowerCase()
  .min(1, 'Email is required.')
  .max(255, 'Email must be at most 255 characters.')
  .email('Enter a valid email address.');

export const fullNameSchema = z
  .string()
  .trim()
  .min(2, 'Full name must be between 2 and 120 characters.')
  .max(120, 'Full name must be between 2 and 120 characters.');

/**
 * Mirrors the backend PasswordPolicy so users get immediate feedback before a request.
 * BCrypt only consumes 72 bytes, so multi-byte characters are measured in UTF-8 bytes too.
 */
export function passwordPolicyIssues(password: string, email: string): string[] {
  const issues: string[] = [];
  if (password.length < PASSWORD_MIN_LENGTH) {
    issues.push(`Password must be at least ${PASSWORD_MIN_LENGTH} characters.`);
  }
  const byteLength = new TextEncoder().encode(password).length;
  if (password.length > PASSWORD_MAX_LENGTH || byteLength > PASSWORD_MAX_LENGTH) {
    issues.push(`Password must be at most ${PASSWORD_MAX_LENGTH} characters.`);
  }
  if (!/\p{L}/u.test(password)) {
    issues.push('Password must contain at least one letter.');
  }
  if (!/\p{Nd}/u.test(password)) {
    issues.push('Password must contain at least one digit.');
  }
  if (email.trim() !== '' && password.toLowerCase() === email.trim().toLowerCase()) {
    issues.push('Password must not be the same as your email.');
  }
  return issues;
}

function addPasswordPolicyIssues(
  password: string,
  email: string,
  path: string,
  context: z.RefinementCtx,
): void {
  for (const message of passwordPolicyIssues(password, email)) {
    context.addIssue({ code: z.ZodIssueCode.custom, path: [path], message });
  }
}

export const loginFormSchema = z.object({
  email: emailSchema,
  password: z.string().min(1, 'Password is required.'),
});

export const registerFormSchema = z
  .object({
    email: emailSchema,
    fullName: fullNameSchema,
    password: z.string().min(1, 'Password is required.'),
    confirmPassword: z.string().min(1, 'Confirm your password.'),
  })
  .superRefine((data, context) => {
    addPasswordPolicyIssues(data.password, data.email, 'password', context);
    if (data.confirmPassword !== '' && data.password !== data.confirmPassword) {
      context.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['confirmPassword'],
        message: 'Passwords do not match.',
      });
    }
  });

export const profileFormSchema = z.object({
  fullName: fullNameSchema,
});

export function createChangePasswordSchema(email: string) {
  return z
    .object({
      currentPassword: z.string().min(1, 'Current password is required.'),
      newPassword: z.string().min(1, 'New password is required.'),
      confirmNewPassword: z.string().min(1, 'Confirm your new password.'),
    })
    .superRefine((data, context) => {
      addPasswordPolicyIssues(data.newPassword, email, 'newPassword', context);
      if (data.confirmNewPassword !== '' && data.newPassword !== data.confirmNewPassword) {
        context.addIssue({
          code: z.ZodIssueCode.custom,
          path: ['confirmNewPassword'],
          message: 'Passwords do not match.',
        });
      }
    });
}

export type LoginFormValues = z.infer<typeof loginFormSchema>;
export type RegisterFormValues = z.infer<typeof registerFormSchema>;
export type ProfileFormValues = z.infer<typeof profileFormSchema>;
export type ChangePasswordFormValues = z.infer<ReturnType<typeof createChangePasswordSchema>>;

export function zodFieldErrors(error: z.ZodError): Record<string, string> {
  const fieldErrors: Record<string, string> = {};
  for (const issue of error.issues) {
    const field = issue.path.map(String).join('.');
    if (field !== '' && fieldErrors[field] === undefined) {
      fieldErrors[field] = issue.message;
    }
  }
  return fieldErrors;
}
