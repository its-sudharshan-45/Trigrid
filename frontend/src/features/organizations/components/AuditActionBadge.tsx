import type { AuditActionType } from '../api/activityApi';

const ACTION_LABELS: Record<AuditActionType, string> = {
  ORGANIZATION_CREATED: 'Organization created',
  ORGANIZATION_UPDATED: 'Organization updated',
  ORGANIZATION_DELETED: 'Organization deleted',
  MEMBER_INVITED: 'Member invited',
  MEMBER_JOINED: 'Member joined',
  MEMBER_ROLE_CHANGED: 'Member role changed',
  MEMBER_REMOVED: 'Member removed',
  MEMBER_LEFT: 'Member left',
  INVITATION_CANCELLED: 'Invitation cancelled',
  INVITATION_REJECTED: 'Invitation rejected',
  WORKFLOW_CREATED: 'Workflow created',
  WORKFLOW_UPDATED: 'Workflow updated',
  WORKFLOW_DELETED: 'Workflow deleted',
  WORKFLOW_ACTIVATED: 'Workflow activated',
  WORKFLOW_DEACTIVATED: 'Workflow deactivated',
  WORKFLOW_WEBHOOK_SECRET_ROTATED: 'Webhook credential rotated',
  INTEGRATION_CREATED: 'Integration created',
  INTEGRATION_CONFIGURATION_UPDATED: 'Integration updated',
  INTEGRATION_ACTIVATED: 'Integration activated',
  INTEGRATION_DEACTIVATED: 'Integration deactivated',
  INTEGRATION_DELETED: 'Integration deleted',
  CONNECTED_ACCOUNT_CONNECTED: 'Account connected',
  CONNECTED_ACCOUNT_DISCONNECTED: 'Account disconnected',
  EXECUTION_CANCEL_REQUESTED: 'Execution cancel requested',
  EXECUTION_RETRY_REQUESTED: 'Execution retry requested',
  ACCESS_DENIED: 'Access denied',
  AUTHORIZATION_FAILURE: 'Authorization failure',
};

function actionClasses(action: AuditActionType): string {
  if (action === 'ACCESS_DENIED' || action === 'AUTHORIZATION_FAILURE') {
    return 'border-rose-500/40 bg-rose-500/10 text-rose-300';
  }
  if (action.startsWith('WORKFLOW_')) {
    return 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300';
  }
  if (action.startsWith('INTEGRATION_') || action.startsWith('CONNECTED_ACCOUNT_')) {
    return 'border-amber-500/40 bg-amber-500/10 text-amber-300';
  }
  if (action.startsWith('MEMBER_') || action.startsWith('INVITATION_')) {
    return 'border-violet-500/40 bg-violet-500/10 text-violet-300';
  }
  if (action.startsWith('EXECUTION_')) {
    return 'border-slate-600 bg-slate-800/80 text-slate-200';
  }
  return 'border-cyan-500/40 bg-cyan-500/10 text-cyan-300';
}

export function AuditActionBadge({ action }: { action: AuditActionType }) {
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold tracking-wide ${actionClasses(action)}`}
    >
      {ACTION_LABELS[action]}
    </span>
  );
}
