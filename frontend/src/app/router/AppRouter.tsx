import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '../layout/AppLayout';
import { ProtectedRoute } from '../routes/ProtectedRoute';
import { PublicOnlyRoute } from '../routes/PublicOnlyRoute';
import { ErrorBoundary } from './ErrorBoundary';
import { GoogleCallbackPage } from '../../features/auth/pages/GoogleCallbackPage';
import { LoginPage } from '../../features/auth/pages/LoginPage';
import { RegisterPage } from '../../features/auth/pages/RegisterPage';
import { useAuthStore } from '../../stores/authStore';

// Route-level code splitting: every authenticated page (and the invitation
// acceptance page) loads on demand so the initial chunk stays small. The
// login entry path stays eager so first paint is never blocked.
const WorkflowEditorPage = lazy(() =>
  import('../../features/editor/pages/WorkflowEditorPage').then((m) => ({ default: m.WorkflowEditorPage })),
);
const AiWorkflowPage = lazy(() =>
  import('../../features/ai/pages/AiWorkflowPage').then((m) => ({ default: m.AiWorkflowPage })),
);
const ExecutionDetailPage = lazy(() =>
  import('../../features/executions/pages/ExecutionDetailPage').then((m) => ({
    default: m.ExecutionDetailPage,
  })),
);
const IntegrationsPage = lazy(() =>
  import('../../features/integrations/pages/IntegrationsPage').then((m) => ({
    default: m.IntegrationsPage,
  })),
);
const ActivityPage = lazy(() =>
  import('../../features/organizations/pages/ActivityPage').then((m) => ({ default: m.ActivityPage })),
);
const DashboardPage = lazy(() =>
  import('../../features/dashboard/pages/DashboardPage').then((m) => ({ default: m.DashboardPage })),
);
const ExecutionsPage = lazy(() =>
  import('../../features/executions/pages/ExecutionsPage').then((m) => ({
    default: m.ExecutionsPage,
  })),
);
const WorkflowsPage = lazy(() =>
  import('../../features/workflows/pages/WorkflowsPage').then((m) => ({ default: m.WorkflowsPage })),
);
const OrganizationsPage = lazy(() =>
  import('../../features/organizations/pages/OrganizationsPage').then((m) => ({
    default: m.OrganizationsPage,
  })),
);
const TeamPage = lazy(() =>
  import('../../features/organizations/pages/TeamPage').then((m) => ({ default: m.TeamPage })),
);
const OrganizationSettingsPage = lazy(() =>
  import('../../features/organizations/pages/OrganizationSettingsPage').then((m) => ({
    default: m.OrganizationSettingsPage,
  })),
);
const AcceptInvitationPage = lazy(() =>
  import('../../features/organizations/pages/AcceptInvitationPage').then((m) => ({
    default: m.AcceptInvitationPage,
  })),
);
const SettingsPage = lazy(() =>
  import('../../features/profile/pages/SettingsPage').then((m) => ({ default: m.SettingsPage })),
);

function RouteFallback() {
  return <div role="status">Loading…</div>;
}

function RootRedirect() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const user = useAuthStore((state) => state.user);
  const isAuthenticated = accessToken !== null && user !== null;

  return <Navigate to={isAuthenticated ? '/dashboard' : '/login'} replace />;
}

export function AppRouter() {
  return (
    <ErrorBoundary>
    <Suspense fallback={<RouteFallback />}>
    <Routes>
      <Route path="/" element={<RootRedirect />} />

      <Route element={<PublicOnlyRoute />}>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/register" element={<RegisterPage />} />
      </Route>

      <Route path="/auth/callback" element={<GoogleCallbackPage />} />

      <Route element={<ProtectedRoute />}>
        <Route path="/invitations/accept" element={<AcceptInvitationPage />} />
        <Route path="/workflows/:workflowId/editor" element={<WorkflowEditorPage />} />

        <Route element={<AppLayout />}>
          <Route path="/dashboard" element={<DashboardPage />} />
          <Route path="/workflows" element={<WorkflowsPage />} />
          <Route path="/ai-builder" element={<AiWorkflowPage />} />
          <Route path="/executions" element={<ExecutionsPage />} />
          <Route path="/executions/:executionId" element={<ExecutionDetailPage />} />
          <Route path="/integrations" element={<IntegrationsPage />} />
          <Route path="/organizations" element={<OrganizationsPage />} />
          <Route path="/organizations/:organizationId/team" element={<TeamPage />} />
          <Route path="/organizations/:organizationId/settings" element={<OrganizationSettingsPage />} />
          <Route path="/organizations/:organizationId/activity" element={<ActivityPage />} />
          <Route path="/settings" element={<SettingsPage />} />
        </Route>
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
    </Suspense>
    </ErrorBoundary>
  );
}
