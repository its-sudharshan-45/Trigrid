export type RetryPolicy = {
  maxRetries: number;
  initialDelayMs: number;
  multiplier: number;
  maxDelayMs: number;
  jitter: number;
};

export type ConditionOperator =
  | 'EQUALS'
  | 'NOT_EQUALS'
  | 'GREATER_THAN'
  | 'LESS_THAN'
  | 'CONTAINS'
  | 'IS_EMPTY'
  | 'IS_NOT_EMPTY';

export type ConditionRule = {
  left: string;
  operator: ConditionOperator;
  right?: string | number | boolean;
};

type NodeBase<T extends string, C> = {
  id: string;
  type: T;
  position: { x: number; y: number };
  data: {
    label: string;
    config: C;
    retry?: Partial<RetryPolicy>;
  };
};

export type WorkflowNode =
  | NodeBase<
      'TRIGGER_WEBHOOK',
      { requireSignature?: boolean; dedupeIdenticalBodiesSeconds?: number }
    >
  | NodeBase<'TRIGGER_MANUAL', Record<string, never>>
  | NodeBase<'TRIGGER_SCHEDULE', { cron?: string; intervalSeconds?: number; timezone?: string }>
  | NodeBase<'TRIGGER_APP_EVENT', { eventName: string }>
  | NodeBase<'CONDITION', { logic: 'AND' | 'OR'; rules: ConditionRule[] }>
  | NodeBase<'ACTION_SEND_EMAIL', { integrationId: string; to: string; subject: string; body: string; cc?: string }>
  | NodeBase<
      'ACTION_HTTP_REQUEST',
      {
        method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
        url: string;
        headers?: Record<string, string>;
        query?: Record<string, string>;
        body?: unknown;
        integrationId?: string;
        timeoutMs?: number;
      }
    >
  | NodeBase<
      'ACTION_OUTBOUND_WEBHOOK',
      {
        method: 'POST' | 'PUT' | 'PATCH' | 'DELETE';
        url: string;
        headers?: Record<string, string>;
        query?: Record<string, string>;
        body?: unknown;
        integrationId?: string;
        timeoutMs?: number;
      }
    >
  | NodeBase<
      'ACTION_DATABASE',
      {
        operation: 'READ' | 'UPSERT' | 'DELETE';
        collection: string;
        key: string;
        fields?: Record<string, unknown>;
      }
    >
  | NodeBase<'ACTION_NOTIFICATION', { title: string; message: string }>
  | NodeBase<'ACTION_DELAY', { durationSeconds: number }>
  | NodeBase<'ACTION_LOG', { message: string; level?: 'DEBUG' | 'INFO' | 'WARN' | 'ERROR' }>
  | NodeBase<'CONTROL_PARALLEL', { failurePolicy?: 'COLLECT' | 'FAIL_FAST' }>
  | NodeBase<'CONTROL_JOIN', Record<string, never>>
  | NodeBase<'CONTROL_LOOP', { source: string; maxIterations?: number }>
  | NodeBase<'ACTION_SET_VARIABLE', { assignments: Record<string, string | number | boolean> }>
  | NodeBase<
      'ACTION_TRANSFORM',
      {
        assignments?: Record<string, string | number | boolean>;
        operations?: Array<{ op: 'UPPERCASE' | 'LOWERCASE' | 'TRIM'; source: string; target: string }>;
      }
    >
  | NodeBase<'ACTION_SUB_WORKFLOW', { workflowId: string; input?: Record<string, unknown> }>
  | NodeBase<
      'ACTION_GOOGLE_SHEETS',
      {
        operation:
          | 'LIST_SPREADSHEETS'
          | 'READ_ROWS'
          | 'APPEND_ROWS'
          | 'UPDATE_ROWS'
          | 'CREATE_SPREADSHEET';
        connectedAccountId: string;
        spreadsheetId?: string;
        range?: string;
        title?: string;
        values?: unknown;
      }
    >
  | NodeBase<
      'ACTION_SLACK',
      {
        operation: 'LIST_CHANNELS' | 'SEND_MESSAGE' | 'SEND_FORMATTED_MESSAGE';
        connectedAccountId: string;
        channel?: string;
        text?: string;
        threadTs?: string;
        blocks?: unknown;
      }
    >
  | NodeBase<
      'ACTION_GITHUB',
      {
        operation: 'LIST_REPOSITORIES' | 'LIST_ISSUES' | 'CREATE_ISSUE' | 'CREATE_ISSUE_COMMENT';
        connectedAccountId: string;
        repo?: string;
        title?: string;
        body?: string;
        labels?: string;
        issueNumber?: number | string;
      }
    >;

export type WorkflowEdge = {
  id: string;
  source: string;
  target: string;
  sourceHandle?: 'true' | 'false' | 'body' | 'done';
};

export type WorkflowDefinition = {
  schemaVersion: 1;
  settings: {
    timeoutSeconds: number;
    retryPolicy: RetryPolicy;
    variables?: Record<string, unknown>;
  };
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
};

