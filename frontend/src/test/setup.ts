import '@testing-library/jest-dom/vitest';
import { configure } from '@testing-library/react';

// The editor's first async load (lazy chunk + React Flow render + workflow
// fetch) can exceed Testing Library's default 1s async-util timeout when the
// full suite runs in parallel workers; that flaked WorkflowEditorPage tests
// even though the same test passes in isolation. A 5s budget removes the
// race without masking genuinely stuck loads.
configure({ asyncUtilTimeout: 5_000 });

// Phase 12: AppRouter lazy-loads heavy pages (React.lazy). Preload those modules
// during setup so the first render in a test file does not race Testing Library's
// default async timeout while Vite transforms the editor bundle under load.
// This only warms the module cache in tests; production code stays code-split.
const lazyPagePreloads = [
  import('../features/editor/pages/WorkflowEditorPage'),
  import('../features/ai/pages/AiWorkflowPage'),
  import('../features/executions/pages/ExecutionDetailPage'),
  import('../features/integrations/pages/IntegrationsPage'),
  import('../features/organizations/pages/ActivityPage'),
  import('../features/dashboard/pages/DashboardPage'),
  import('../features/executions/pages/ExecutionsPage'),
  import('../features/workflows/pages/WorkflowsPage'),
  import('../features/organizations/pages/OrganizationsPage'),
  import('../features/organizations/pages/TeamPage'),
  import('../features/organizations/pages/OrganizationSettingsPage'),
  import('../features/organizations/pages/AcceptInvitationPage'),
  import('../features/profile/pages/SettingsPage'),
];
// Errors surface through the affected test itself; never fail unrelated suites here.
await Promise.allSettled(lazyPagePreloads);

if (typeof globalThis.ResizeObserver === 'undefined') {
  class ResizeObserverStub implements ResizeObserver {
    constructor(_callback: ResizeObserverCallback) {}

    observe(): void {}

    unobserve(): void {}

    disconnect(): void {}
  }

  globalThis.ResizeObserver = ResizeObserverStub;
}
