import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '../layout/AppLayout';
import { ProtectedRoute } from '../routes/ProtectedRoute';
import { PublicOnlyRoute } from '../routes/PublicOnlyRoute';
import { GoogleCallbackPage } from '../../features/auth/pages/GoogleCallbackPage';
import { LoginPage } from '../../features/auth/pages/LoginPage';
import { RegisterPage } from '../../features/auth/pages/RegisterPage';
import { DashboardPage } from '../../features/dashboard/pages/DashboardPage';
import { ExecutionsPage } from '../../features/executions/pages/ExecutionsPage';
import { AcceptInvitationPage } from '../../features/organizations/pages/AcceptInvitationPage';
import { OrganizationSettingsPage } from '../../features/organizations/pages/OrganizationSettingsPage';
import { OrganizationsPage } from '../../features/organizations/pages/OrganizationsPage';
import { TeamPage } from '../../features/organizations/pages/TeamPage';
import { SettingsPage } from '../../features/profile/pages/SettingsPage';
import { WorkflowsPage } from '../../features/workflows/pages/WorkflowsPage';
import { useAuthStore } from '../../stores/authStore';

// Phase 12: route-level code splitting for the heaviest pages (editor pulls in
// React Flow; AI/integrations/activity are large feature bundles). The login
// entry path stays in the initial chunk so first paint is never blocked.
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
  );
}
