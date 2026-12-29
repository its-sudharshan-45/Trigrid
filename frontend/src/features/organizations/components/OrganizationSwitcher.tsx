import { useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { useOrganizationStore } from '../../../stores/organizationStore';
import { listOrganizations, setActiveOrganization } from '../api/organizationApi';

/**
 * Organization switcher in the main navigation. The list is loaded lazily
 * (on first focus/interaction, or after visiting the Organizations page)
 * instead of on every layout mount. Selection is re-validated by the backend.
 */
export function OrganizationSwitcher() {
  const organizations = useOrganizationStore((state) => state.organizations);
  const activeOrganizationId = useOrganizationStore((state) => state.activeOrganizationId);
  const setOrganizations = useOrganizationStore((state) => state.setOrganizations);
  const setActiveOrganizationId = useOrganizationStore((state) => state.setActiveOrganizationId);
  const navigate = useNavigate();

  const ensureLoaded = useCallback(() => {
    if (useOrganizationStore.getState().organizations.length > 0) {
      return;
    }
    listOrganizations()
      .then((orgs) => setOrganizations(orgs))
      .catch(() => {
        // Best-effort UI; resource APIs still enforce access server-side.
      });
  }, [setOrganizations]);

  async function handleChange(nextId: string) {
    if (!nextId) return;
    try {
      await setActiveOrganization(nextId);
      setActiveOrganizationId(nextId);
    } catch {
      // Keep the previous selection; the backend rejected the switch.
    }
  }

  const activeOrganization = organizations.find((org) => org.id === activeOrganizationId);

  return (
    <div className="space-y-1.5 px-3 pb-4">
      <label htmlFor="organization-switcher" className="block text-xs font-medium text-slate-400">
        Organization
      </label>
      <div className="flex gap-2">
        <select
          id="organization-switcher"
          aria-label="Active organization"
          className="min-w-0 flex-1 rounded-lg border border-slate-700 bg-slate-950 px-2.5 py-2 text-sm text-slate-100 focus:border-cyan-400 focus:outline-none"
          value={activeOrganizationId ?? ''}
          onFocus={ensureLoaded}
          onPointerDown={ensureLoaded}
          onChange={(event) => void handleChange(event.target.value)}
        >
          <option value="" disabled>
            {activeOrganization?.name ?? 'Select organization'}
          </option>
          {organizations.map((org) => (
            <option key={org.id} value={org.id}>
              {org.name}
              {org.role ? ` (${org.role})` : ''}
            </option>
          ))}
        </select>
        <button
          type="button"
          aria-label="Create organization"
          className="rounded-lg border border-slate-700 bg-slate-900 px-2.5 text-slate-100 hover:border-slate-500"
          onClick={() => navigate('/organizations')}
        >
          +
        </button>
      </div>
    </div>
  );
}
