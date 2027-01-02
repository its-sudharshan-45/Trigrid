import { Component } from 'react';
import type { ErrorInfo, ReactNode } from 'react';

type ErrorBoundaryProps = {
  children: ReactNode;
};

type ErrorBoundaryState = {
  hasError: boolean;
};

/**
 * Catches render errors (notably failed lazy-chunk loads after a redeploy,
 * where a stale tab requests a hashed chunk that no longer exists) instead
 * of blanking the whole app. Reloading fetches the current index.html and
 * chunk graph.
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    // No telemetry endpoint exists yet; keep the detail in the console for
    // local diagnosis without crashing the tree.
    console.error('Render failed', error, info.componentStack);
  }

  render(): ReactNode {
    if (!this.state.hasError) {
      return this.props.children;
    }
    return (
      <div role="alert" className="flex min-h-screen items-center justify-center bg-slate-950 p-4">
        <div className="w-full max-w-md space-y-4 rounded-2xl border border-slate-700 bg-slate-900 p-6 text-center">
          <h1 className="text-lg font-semibold text-white">Something went wrong</h1>
          <p className="text-sm text-slate-300">
            The app hit an unexpected error, possibly because a new version was deployed while this
            page was open.
          </p>
          <button
            type="button"
            onClick={() => window.location.reload()}
            className="rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 transition hover:bg-cyan-400 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-300"
          >
            Reload the app
          </button>
        </div>
      </div>
    );
  }
}
