import { create } from 'zustand';

export type OrganizationRole = 'OWNER' | 'ADMIN' | 'EDITOR' | 'VIEWER';

export type OrganizationSummary = {
  id: string;
  name: string;
  description?: string | null;
  ownerId: string;
  role?: OrganizationRole | null;
  memberCount: number;
  createdAt: string;
  updatedAt: string;
};

const STORAGE_KEY = 'trigrid.activeOrganizationId';

function readStoredOrganizationId(): string | null {
  try {
    return window.localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

type OrganizationState = {
  organizations: OrganizationSummary[];
  activeOrganizationId: string | null;
  setOrganizations: (organizations: OrganizationSummary[]) => void;
  setActiveOrganizationId: (organizationId: string | null) => void;
  clearOrganizations: () => void;
};

/**
 * Active organization selection. Only the non-secret organization id is
 * persisted (localStorage); the backend re-verifies membership on every
 * request, and the id is sent as the X-Organization-Id header.
 */
export const useOrganizationStore = create<OrganizationState>((set) => ({
  organizations: [],
  activeOrganizationId: readStoredOrganizationId(),
  setOrganizations: (organizations) =>
    set((state) => {
      const active =
        state.activeOrganizationId &&
        organizations.some((org) => org.id === state.activeOrganizationId)
          ? state.activeOrganizationId
          : (organizations.find((org) => org.role === 'OWNER')?.id ??
            organizations[0]?.id ??
            null);
      return { organizations, activeOrganizationId: active };
    }),
  setActiveOrganizationId: (organizationId) => {
    try {
      if (organizationId === null) {
        window.localStorage.removeItem(STORAGE_KEY);
      } else {
        window.localStorage.setItem(STORAGE_KEY, organizationId);
      }
    } catch {
      // storage unavailable: keep the in-memory selection only
    }
    set({ activeOrganizationId: organizationId });
  },
  clearOrganizations: () => {
    try {
      window.localStorage.removeItem(STORAGE_KEY);
    } catch {
      // ignore
    }
    set({ organizations: [], activeOrganizationId: null });
  },
}));

export function activeOrganizationRole(
  organizations: OrganizationSummary[],
  activeOrganizationId: string | null,
): OrganizationRole | null {
  const org = organizations.find((candidate) => candidate.id === activeOrganizationId);
  return org?.role ?? null;
}

export function canManageMembers(role: OrganizationRole | null): boolean {
  return role === 'OWNER' || role === 'ADMIN';
}

export function canViewAuditLog(role: OrganizationRole | null): boolean {
  return role === 'OWNER' || role === 'ADMIN';
}

export function canManageWorkflows(role: OrganizationRole | null): boolean {
  return role === 'OWNER' || role === 'ADMIN' || role === 'EDITOR';
}
