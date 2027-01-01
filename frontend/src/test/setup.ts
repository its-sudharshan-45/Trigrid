import '@testing-library/jest-dom/vitest';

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
