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
  | NodeBase<'TRIGGER_WEBHOOK', { requireSignature?: boolean }>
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
  | NodeBase<'ACTION_LOG', { message: string; level?: 'DEBUG' | 'INFO' | 'WARN' | 'ERROR' }>;

export type WorkflowEdge = {
  id: string;
  source: string;
  target: string;
  sourceHandle?: 'true' | 'false';
};

export type WorkflowDefinition = {
  schemaVersion: 1;
  settings: {
    timeoutSeconds: number;
    retryPolicy: RetryPolicy;
  };
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
};

