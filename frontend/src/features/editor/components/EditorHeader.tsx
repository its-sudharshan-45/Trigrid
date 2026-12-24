import { Link } from 'react-router-dom';
import { Button } from '../../../components/ui/Button';
import type { WorkflowStatus } from '../../workflows/api/workflowApi';
import { WorkflowStatusBadge } from '../../workflows/components/WorkflowStatusBadge';

export type EditorStatusAction = 'activate' | 'deactivate';

type EditorHeaderProps = {
  workflowName: string;
  workflowStatus: WorkflowStatus | null;
  isDirty: boolean;
  onBackRequest: () => void;
  onSave: () => void;
  canSave: boolean;
  isSaving: boolean;
  onActivate: () => void;
  onDeactivate: () => void;
  onRunRequest?: () => void;
  statusAction: EditorStatusAction | null;
};

function getSaveTitle(canSave: boolean, statusAction: EditorStatusAction | null): string {
  if (!canSave) {
    return 'Load a workflow before saving';
  }
  if (statusAction !== null) {
    return 'Wait for the workflow status update to finish';
  }
  return 'Save a new version of this workflow';
}

function getActivateTitle(
  workflowStatus: WorkflowStatus | null,
  isDirty: boolean,
  isSaving: boolean,
  statusAction: EditorStatusAction | null,
): string {
  if (workflowStatus === null) {
    return 'Load a workflow before activating';
  }
  if (isDirty) {
    return 'Save your changes before activating';
  }
  if (statusAction === 'activate') {
    return 'Activating workflow';
  }
  if (isSaving) {
    return 'Wait for the save to finish before activating';
  }
  return 'Activate the latest saved version of this workflow';
}

function getDeactivateTitle(
  isSaving: boolean,
  statusAction: EditorStatusAction | null,
): string {
  if (statusAction === 'deactivate') {
    return 'Deactivating workflow';
  }
  if (isSaving) {
    return 'Wait for the save to finish before deactivating';
  }
  return 'Deactivate this workflow';
}

export function EditorHeader({
  workflowName,
  workflowStatus,
  isDirty,
  onBackRequest,
  onSave,
  canSave,
  isSaving,
  onActivate,
  onDeactivate,
  onRunRequest,
  statusAction,
}: EditorHeaderProps) {
  const isActivating = statusAction === 'activate';
  const isDeactivating = statusAction === 'deactivate';
  const activateDisabled =
    workflowStatus === null || isDirty || isSaving || statusAction !== null;
  const deactivateDisabled = isSaving || statusAction !== null;

  return (
    <header className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-b border-slate-800 bg-slate-900/80 px-4 py-3 sm:px-6">
      <div className="flex min-w-0 items-center gap-3">
        <Link
          to="/workflows"
          aria-label="Back to workflows"
          onClick={(event) => {
            if (isDirty) {
              event.preventDefault();
              onBackRequest();
            }
          }}
          className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-2 text-xs font-semibold text-slate-200 transition hover:border-slate-500 hover:bg-slate-800 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-cyan-400"
        >
          <svg
            viewBox="0 0 20 20"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.75"
            aria-hidden="true"
            className="h-4 w-4"
          >
            <path d="M11.5 4.5 6 10l5.5 5.5" strokeLinecap="round" strokeLinejoin="round" />
          </svg>
          <span className="hidden sm:inline">Workflows</span>
        </Link>

        <div className="min-w-0">
          <p className="text-[11px] font-semibold uppercase tracking-[0.2em] text-cyan-400">
            Workflow builder
          </p>
          <div className="flex min-w-0 flex-wrap items-center gap-2">
            <h1 className="truncate text-base font-semibold text-white sm:text-lg" title={workflowName}>
              {workflowName}
            </h1>
            {workflowStatus !== null ? <WorkflowStatusBadge status={workflowStatus} /> : null}
            {isDirty ? (
              <span className="inline-flex items-center rounded-full border border-amber-500/40 bg-amber-500/10 px-2.5 py-0.5 text-xs font-semibold tracking-wide text-amber-200">
                Unsaved changes
              </span>
            ) : null}
          </div>
        </div>
      </div>

      <div className="flex shrink-0 items-center gap-2">
        {onRunRequest !== undefined ? (
          <Button
            variant="secondary"
            onClick={onRunRequest}
            disabled={workflowStatus === null || isSaving || statusAction !== null}
            title={
              isDirty
                ? 'Save your changes before running the latest version'
                : 'Run the latest saved version now'
            }
          >
            Run
          </Button>
        ) : null}
        <Button
          variant="secondary"
          onClick={onSave}
          disabled={!canSave || isSaving || statusAction !== null}
          aria-busy={isSaving ? true : undefined}
          title={getSaveTitle(canSave, statusAction)}
        >
          {isSaving ? 'Saving...' : 'Save'}
        </Button>
        {workflowStatus === 'ACTIVE' ? (
          <Button
            variant="secondary"
            onClick={onDeactivate}
            disabled={deactivateDisabled}
            aria-busy={isDeactivating ? true : undefined}
            title={getDeactivateTitle(isSaving, statusAction)}
          >
            {isDeactivating ? 'Deactivating...' : 'Deactivate'}
          </Button>
        ) : (
          <Button
            onClick={onActivate}
            disabled={activateDisabled}
            aria-busy={isActivating ? true : undefined}
            title={getActivateTitle(workflowStatus, isDirty, isSaving, statusAction)}
          >
            {isActivating ? 'Activating...' : 'Activate'}
          </Button>
        )}
      </div>
    </header>
  );
}
