import { create } from 'zustand';

export type AuthUserRole = 'USER' | 'ADMIN';

export type AuthUser = {
  id: string;
  email: string;
  fullName: string;
  role: AuthUserRole;
};

type AuthState = {
  accessToken: string | null;
  user: AuthUser | null;
  setSession: (accessToken: string, user: AuthUser) => void;
  updateUser: (user: AuthUser) => void;
  clearSession: () => void;
};

/**
 * In-memory auth session store. Access tokens are never persisted to localStorage,
 * sessionStorage, cookies, or any other browser storage.
 */
export const useAuthStore = create<AuthState>((set) => ({
  accessToken: null,
  user: null,
  setSession: (accessToken, user) => set({ accessToken, user }),
  updateUser: (user) => set({ user }),
  clearSession: () => set({ accessToken: null, user: null }),
}));
