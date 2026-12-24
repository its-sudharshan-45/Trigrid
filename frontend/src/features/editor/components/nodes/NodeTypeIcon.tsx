import type { ReactNode } from 'react';
import type { WorkflowNodeType } from '../../constants/nodePalette';

const NODE_ICONS: Record<WorkflowNodeType, ReactNode> = {
  TRIGGER_WEBHOOK: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M3 12h18" />
      <path d="M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3Z" />
    </>
  ),
  TRIGGER_MANUAL: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m10 8 6 4-6 4V8Z" />
    </>
  ),
  TRIGGER_SCHEDULE: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3 2" />
    </>
  ),
  TRIGGER_APP_EVENT: <path d="M13 2 4 14h6l-1 8 9-12h-6l1-8Z" />,
  CONDITION: (
    <>
      <path d="m12 3 9 9-9 9-9-9 9-9Z" />
      <path d="M9.8 9.5a2.2 2.2 0 1 1 3.8 1.5c-.9.8-1.6 1.4-1.6 2.5" />
      <path d="M12 16.5h.01" />
    </>
  ),
  ACTION_SEND_EMAIL: (
    <>
      <rect x="3" y="5" width="18" height="14" rx="2" />
      <path d="m4 7 8 6 8-6" />
    </>
  ),
  ACTION_HTTP_REQUEST: (
    <>
      <path d="M21 3 10 14" />
      <path d="m21 3-7 18-4-7-7-4 18-7Z" />
    </>
  ),
  ACTION_DATABASE: (
    <>
      <ellipse cx="12" cy="5" rx="8" ry="3" />
      <path d="M4 5v6c0 1.7 3.6 3 8 3s8-1.3 8-3V5" />
      <path d="M4 11v6c0 1.7 3.6 3 8 3s8-1.3 8-3v-6" />
    </>
  ),
  ACTION_NOTIFICATION: (
    <>
      <path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9" />
      <path d="M10 21h4" />
    </>
  ),
  ACTION_DELAY: (
    <>
      <circle cx="12" cy="13" r="8" />
      <path d="M12 9v4l2.5 2.5" />
      <path d="M9 2h6" />
    </>
  ),
  ACTION_LOG: (
    <>
      <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8l-5-5Z" />
      <path d="M14 3v5h5M9 13h6M9 17h6" />
    </>
  ),
};

type NodeTypeIconProps = {
  type: WorkflowNodeType;
  className?: string;
};

export function NodeTypeIcon({ type, className = 'h-4 w-4' }: NodeTypeIconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      className={className}
    >
      {NODE_ICONS[type]}
    </svg>
  );
}
