import type { WorkflowStatus } from '../api/workflowApi';

const STATUS_LABELS: Record<WorkflowStatus, string> = {
  DRAFT: 'Draft',
  ACTIVE: 'Active',
  INACTIVE: 'Inactive',
};

const STATUS_CLASSES: Record<WorkflowStatus, string> = {
  DRAFT: 'border-slate-600 bg-slate-800/80 text-slate-200',
  ACTIVE: 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300',
  INACTIVE: 'border-amber-500/40 bg-amber-500/10 text-amber-300',
};

type WorkflowStatusBadgeProps = {
  status: WorkflowStatus;
};

export function WorkflowStatusBadge({ status }: WorkflowStatusBadgeProps) {
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold tracking-wide ${STATUS_CLASSES[status]}`}
    >
      {STATUS_LABELS[status]}
    </span>
  );
}
