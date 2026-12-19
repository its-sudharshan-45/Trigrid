import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { resolvePostLoginDestination } from '../../lib/navigation';
import { useAuthStore } from '../../stores/authStore';

/**
 * Keeps already-authenticated users out of login and registration pages.
 * A signed-in user arriving from a protected route is returned there.
 */
export function PublicOnlyRoute() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const user = useAuthStore((state) => state.user);
  const location = useLocation();

  if (accessToken !== null && user !== null) {
    const state = location.state as { from?: unknown } | null;
    return <Navigate to={resolvePostLoginDestination(state?.from)} replace />;
  }

  return <Outlet />;
}
