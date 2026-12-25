import { z } from 'zod';
import { apiClient } from '../../../lib/apiClient';
import type { AuthUser, AuthUserRole } from '../../../stores/authStore';
import type { components } from '../../../types/api/schema';

export type RegisterAccountInput = components['schemas']['RegisterRequest'];
export type LoginAccountInput = components['schemas']['LoginRequest'];
export type UpdateProfileInput = components['schemas']['UpdateProfileRequest'];
export type ChangePasswordInput = components['schemas']['ChangePasswordRequest'];

type LoginEnvelope = components['schemas']['ApiResponseLoginResponse'];
type RegisterEnvelope = components['schemas']['ApiResponseRegisterResponse'];
type UserEnvelope = components['schemas']['ApiResponseUserResponse'];
type AuthUserEnvelope = components['schemas']['ApiResponseAuthUserResponse'];

const roleSchema: z.ZodType<AuthUserRole> = z.enum(['USER', 'ADMIN']);

const authUserSchema = z.object({
  id: z.string().uuid(),
  email: z.string().min(1),
  fullName: z.string().min(1),
  role: roleSchema,
});

const loginResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    accessToken: z.string().min(1),
    tokenType: z.literal('Bearer'),
    expiresIn: z.number().int().positive(),
    user: authUserSchema,
  }),
});

const registerResponseSchema = z.object({
  success: z.literal(true),
  data: z.object({
    id: z.string().uuid(),
    email: z.string().min(1),
    fullName: z.string().min(1),
    role: roleSchema,
    createdAt: z.string().min(1),
  }),
});

const userResponseSchema = z.object({
  success: z.literal(true),
  data: authUserSchema,
});

export type LoginResult = {
  accessToken: string;
  user: AuthUser;
};

function toAuthUser(user: z.infer<typeof authUserSchema>): AuthUser {
  return {
    id: user.id,
    email: user.email,
    fullName: user.fullName,
    role: user.role,
  };
}

export async function registerAccount(input: RegisterAccountInput): Promise<void> {
  const response = await apiClient.post<RegisterEnvelope>('/auth/register', input);
  registerResponseSchema.parse(response.data);
}

const googleConfigSchema = z.object({
  enabled: z.boolean(),
  supabaseUrl: z.string().nullable().optional(),
});

export type GoogleConfig = z.infer<typeof googleConfigSchema>;

export async function getGoogleConfig(): Promise<GoogleConfig> {
  const response = await apiClient.get('/auth/google/config');
  return googleConfigSchema.parse(response.data.data ?? response.data);
}

export async function loginWithGoogle(accessToken: string): Promise<LoginResult> {
  const response = await apiClient.post<LoginEnvelope>('/auth/google', { accessToken });
  const parsed = loginResponseSchema.parse(response.data);
  return {
    accessToken: parsed.data.accessToken,
    user: toAuthUser(parsed.data.user),
  };
}

export async function loginAccount(input: LoginAccountInput): Promise<LoginResult> {
  const response = await apiClient.post<LoginEnvelope>('/auth/login', input);
  const parsed = loginResponseSchema.parse(response.data);
  return {
    accessToken: parsed.data.accessToken,
    user: toAuthUser(parsed.data.user),
  };
}

export async function getCurrentAccount(): Promise<AuthUser> {
  const response = await apiClient.get<AuthUserEnvelope>('/auth/me');
  const parsed = userResponseSchema.parse(response.data);
  return toAuthUser(parsed.data);
}

export async function updateAccountProfile(input: UpdateProfileInput): Promise<AuthUser> {
  const response = await apiClient.put<UserEnvelope>('/users/me', input);
  const parsed = userResponseSchema.parse(response.data);
  return toAuthUser(parsed.data);
}

export async function changeAccountPassword(input: ChangePasswordInput): Promise<void> {
  await apiClient.put<void>('/users/me/password', input);
}
