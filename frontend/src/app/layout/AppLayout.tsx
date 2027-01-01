import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { Button } from '../../components/ui/Button';
import { OrganizationSwitcher } from '../../features/organizations/components/OrganizationSwitcher';
import { useAuthStore } from '../../stores/authStore';
import { canViewAuditLog, useOrganizationStore } from '../../stores/organizationStore';

const NAV_LINK_CLASSES = ({ isActive }: { isActive: boolean }) =>
  [
    'block rounded-lg px-3 py-2 text-sm font-medium transition',
    isActive
      ? 'bg-cyan-500/15 text-cyan-300'
      : 'text-slate-300 hover:bg-slate-800 hover:text-white',
  ].join(' ');

export function AppLayout() {
  const user = useAuthStore((state) => state.user);
  const clearSession = useAuthStore((state) => state.clearSession);
  const clearOrganizations = useOrganizationStore((state) => state.clearOrganizations);
  const activeOrganizationId = useOrganizationStore((state) => state.activeOrganizationId);
  const organizations = useOrganizationStore((state) => state.organizations);
  const navigate = useNavigate();

  const activeRole =
    organizations.find((org) => org.id === activeOrganizationId)?.role ?? null;
  // Hide the Activity entry only when the caller's role is known to lack
  // audit access; the backend enforces VIEW_AUDIT_LOG regardless.
  const showActivity = activeRole === null || canViewAuditLog(activeRole);

  function handleLogout() {
    clearSession();
    clearOrganizations();
    navigate('/login', { replace: true });
  }

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100">
      <div className="mx-auto flex min-h-screen max-w-7xl flex-col md:flex-row">
        <aside className="w-full border-b border-slate-800 bg-slate-900/50 md:w-64 md:shrink-0 md:border-b-0 md:border-r">
          <div className="px-6 py-6">
            <p className="text-sm font-semibold uppercase tracking-[0.25em] text-cyan-400">Trigrid</p>
            <p className="mt-1.5 text-xs text-slate-400">Build once. Automate everything.</p>
          </div>
          <OrganizationSwitcher />
          <nav aria-label="Main navigation" className="space-y-1 px-3 pb-5">
            <NavLink to="/dashboard" className={NAV_LINK_CLASSES}>
              Dashboard
            </NavLink>
            <NavLink to="/workflows" className={NAV_LINK_CLASSES}>
              Workflows
            </NavLink>
            <NavLink to="/executions" className={NAV_LINK_CLASSES}>
              Executions
            </NavLink>
            <NavLink to="/integrations" className={NAV_LINK_CLASSES}>
              Integrations
            </NavLink>
            <NavLink to="/organizations" className={NAV_LINK_CLASSES}>
              Organizations
            </NavLink>
            <NavLink
              to={activeOrganizationId ? `/organizations/${activeOrganizationId}/team` : '/organizations'}
              className={NAV_LINK_CLASSES}
            >
              Team
            </NavLink>
            {showActivity ? (
              <NavLink
                to={activeOrganizationId ? `/organizations/${activeOrganizationId}/activity` : '/organizations'}
                className={NAV_LINK_CLASSES}
              >
                Activity
              </NavLink>
            ) : null}
            <NavLink to="/settings" className={NAV_LINK_CLASSES}>
              Settings
            </NavLink>
          </nav>
        </aside>

        <div className="flex min-w-0 flex-1 flex-col">
          <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 px-6 py-4">
            <div className="min-w-0">
              <p className="truncate text-sm font-medium text-white">{user?.fullName}</p>
              <p className="truncate text-xs text-slate-400">{user?.email}</p>
            </div>
            <div className="flex items-center gap-3">
              {user ? (
                <span className="rounded-full border border-slate-700 px-2.5 py-1 text-xs font-semibold tracking-wide text-slate-300">
                  {user.role}
                </span>
              ) : null}
              <Button variant="secondary" onClick={handleLogout}>
                Log out
              </Button>
            </div>
          </header>

          <main className="flex-1 px-6 py-8 lg:px-10">
            <Outlet />
          </main>
        </div>
      </div>
    </div>
  );
}
