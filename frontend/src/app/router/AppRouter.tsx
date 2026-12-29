import { Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '../layout/AppLayout';
import { ProtectedRoute } from '../routes/ProtectedRoute';
import { PublicOnlyRoute } from '../routes/PublicOnlyRoute';
import { GoogleCallbackPage } from '../../features/auth/pages/GoogleCallbackPage';
import { LoginPage } from '../../features/auth/pages/LoginPage';
import { RegisterPage } from '../../features/auth/pages/RegisterPage';
import { AiWorkflowPage } from '../../features/ai/pages/AiWorkflowPage';
import { DashboardPage } from '../../features/dashboard/pages/DashboardPage';
import { WorkflowEditorPage } from '../../features/editor/pages/WorkflowEditorPage';
import { ExecutionDetailPage } from '../../features/executions/pages/ExecutionDetailPage';
import { ExecutionsPage } from '../../features/executions/pages/ExecutionsPage';
import { IntegrationsPage } from '../../features/integrations/pages/IntegrationsPage';
import { AcceptInvitationPage } from '../../features/organizations/pages/AcceptInvitationPage';
import { OrganizationSettingsPage } from '../../features/organizations/pages/OrganizationSettingsPage';
import { OrganizationsPage } from '../../features/organizations/pages/OrganizationsPage';
import { TeamPage } from '../../features/organizations/pages/TeamPage';
import { SettingsPage } from '../../features/profile/pages/SettingsPage';
import { WorkflowsPage } from '../../features/workflows/pages/WorkflowsPage';
import { useAuthStore } from '../../stores/authStore';

function RootRedirect() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const user = useAuthStore((state) => state.user);
  const isAuthenticated = accessToken !== null && user !== null;

  return <Navigate to={isAuthenticated ? '/dashboard' : '/login'} replace />;
}

export function AppRouter() {
  return (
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
          <Route path="/settings" element={<SettingsPage />} />
        </Route>
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
