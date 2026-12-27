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
  ACTION_OUTBOUND_WEBHOOK: (
    <>
      <path d="M15 3h6v6" />
      <path d="M21 3 10 14" />
      <path d="M21 14v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5" />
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
  CONTROL_PARALLEL: (
    <>
      <path d="M4 5v6c0 3 2 5 5 5h6" />
      <path d="M4 19v-4c0-2 1-4 3-4" />
      <path d="m12 12 7-3" />
      <path d="m12 9 3 6" />
      <circle cx="4" cy="5" r="1.6" />
      <circle cx="19" cy="9" r="1.6" />
      <circle cx="15" cy="15" r="1.6" />
    </>
  ),
  CONTROL_JOIN: (
    <>
      <path d="M19 5v4c0 3-2 5-5 5H8" />
      <path d="M19 19v-4c0-2-1-4-3-4" />
      <path d="M8 12v3" />
      <circle cx="19" cy="5" r="1.6" />
      <circle cx="19" cy="19" r="1.6" />
      <circle cx="5" cy="12" r="1.6" />
    </>
  ),
  CONTROL_LOOP: (
    <>
      <path d="m17 2 3 3-3 3" />
      <path d="M3 11v-1a4 4 0 0 1 4-4h13" />
      <path d="m7 22-3-3 3-3" />
      <path d="M21 13v1a4 4 0 0 1-4 4H4" />
    </>
  ),
  ACTION_SET_VARIABLE: (
    <>
      <path d="M4 7V5h16v2" />
      <path d="M12 5v14" />
      <path d="m9 16 3 3 3-3" />
    </>
  ),
  ACTION_TRANSFORM: (
    <>
      <path d="M7 4 3 8l4 4" />
      <path d="M3 8h13" />
      <path d="m17 12 4 4-4 4" />
      <path d="M21 16H8" />
    </>
  ),
  ACTION_SUB_WORKFLOW: (
    <>
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <rect x="8" y="8" width="8" height="8" rx="1.5" />
    </>
  ),
  ACTION_GOOGLE_SHEETS: (
    <>
      <rect x="3" y="4" width="18" height="16" rx="2" />
      <path d="M3 9h18M3 14h18M9 9v11M15 9v11" />
    </>
  ),
  ACTION_SLACK: (
    <path d="M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5Z" />
  ),
  ACTION_GITHUB: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M8.5 12.5c.8-.7 2.2-.7 3 0M12 12v3.5" />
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
