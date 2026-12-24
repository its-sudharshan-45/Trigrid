import type { ExecutionStatus } from '../api/executionApi';

const STATUS_LABELS: Record<ExecutionStatus, string> = {
  PENDING: 'Pending',
  RUNNING: 'Running',
  RETRYING: 'Retrying',
  SUCCESS: 'Success',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled',
};

const STATUS_CLASSES: Record<ExecutionStatus, string> = {
  PENDING: 'border-slate-600 bg-slate-800/80 text-slate-200',
  RUNNING: 'border-cyan-500/40 bg-cyan-500/10 text-cyan-300',
  RETRYING: 'border-amber-500/40 bg-amber-500/10 text-amber-300',
  SUCCESS: 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300',
  FAILED: 'border-rose-500/40 bg-rose-500/10 text-rose-300',
  CANCELLED: 'border-slate-600 bg-slate-800/80 text-slate-400',
};

export function ExecutionStatusBadge({ status }: { status: ExecutionStatus }) {
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold tracking-wide ${STATUS_CLASSES[status]}`}
    >
      {STATUS_LABELS[status]}
    </span>
  );
}

export function isTerminalExecutionStatus(status: ExecutionStatus): boolean {
  return status === 'SUCCESS' || status === 'FAILED' || status === 'CANCELLED';
}
