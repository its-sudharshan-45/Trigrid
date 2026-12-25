-- Phase 5: Execution Reliability & Resilience (idempotent; safe via Flyway or manual Supabase SQL Editor run)
-- No destructive statements. Additive only.

ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS current_attempt INTEGER NOT NULL DEFAULT 1;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS max_attempts INTEGER NOT NULL DEFAULT 4;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS next_retry_at TIMESTAMPTZ;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS failure_kind VARCHAR(20);
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS cancel_requested_at TIMESTAMPTZ;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS recovery_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS last_recovery_at TIMESTAMPTZ;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS idempotency_expires_at TIMESTAMPTZ;

DO $$ BEGIN
  ALTER TABLE trigrid.executions ADD CONSTRAINT ck_executions_failure_kind
    CHECK (failure_kind IS NULL OR failure_kind IN ('RETRYABLE','NON_RETRYABLE','TIMEOUT','CANCELLED','UNKNOWN'));
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS failure_kind VARCHAR(20);
ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS operation_key VARCHAR(255);
ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS outcome_uncertain BOOLEAN NOT NULL DEFAULT FALSE;

DO $$ BEGIN
  ALTER TABLE trigrid.execution_steps ADD CONSTRAINT ck_execution_steps_failure_kind
    CHECK (failure_kind IS NULL OR failure_kind IN ('RETRYABLE','NON_RETRYABLE','TIMEOUT','CANCELLED','UNKNOWN'));
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_execution_steps_operation_key
  ON trigrid.execution_steps (operation_key) WHERE operation_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_execution_steps_resume_due
  ON trigrid.execution_steps (resume_at) WHERE status IN ('WAITING','RETRYING');
CREATE INDEX IF NOT EXISTS idx_executions_retry_due
  ON trigrid.executions (next_retry_at) WHERE status = 'RETRYING';
CREATE INDEX IF NOT EXISTS idx_executions_status_created
  ON trigrid.executions (status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_executions_retry_of
  ON trigrid.executions (retry_of_execution_id) WHERE retry_of_execution_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_executions_failed
  ON trigrid.executions (created_at DESC) WHERE status = 'FAILED';

CREATE TABLE IF NOT EXISTS trigrid.execution_attempts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    execution_id UUID NOT NULL REFERENCES trigrid.executions(id) ON DELETE CASCADE,
    attempt_no INTEGER NOT NULL,
    triggered_by VARCHAR(20) NOT NULL DEFAULT 'INITIAL',
    status VARCHAR(20) NOT NULL,
    error_code VARCHAR(60),
    error_message TEXT,
    failure_kind VARCHAR(20),
    next_retry_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    duration_ms BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_execution_attempts_exec_no UNIQUE (execution_id, attempt_no),
    CONSTRAINT ck_execution_attempts_status CHECK (status IN ('PENDING','RUNNING','RETRYING','SUCCESS','FAILED','CANCELLED')),
    CONSTRAINT ck_execution_attempts_trigger CHECK (triggered_by IN ('INITIAL','RETRY','RECOVERY','MANUAL_RETRY'))
);
CREATE INDEX IF NOT EXISTS idx_execution_attempts_exec ON trigrid.execution_attempts (execution_id, attempt_no);

CREATE TABLE IF NOT EXISTS trigrid.step_attempts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    execution_id UUID NOT NULL REFERENCES trigrid.executions(id) ON DELETE CASCADE,
    step_id UUID REFERENCES trigrid.execution_steps(id) ON DELETE CASCADE,
    node_id VARCHAR(64) NOT NULL,
    attempt_no INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    error_code VARCHAR(60),
    error_message TEXT,
    failure_kind VARCHAR(20),
    outcome_uncertain BOOLEAN NOT NULL DEFAULT FALSE,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    duration_ms BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_step_attempts_status CHECK (status IN ('PENDING','RUNNING','WAITING','RETRYING','SUCCESS','FAILED','SKIPPED'))
);
CREATE INDEX IF NOT EXISTS idx_step_attempts_exec ON trigrid.step_attempts (execution_id, attempt_no);
CREATE INDEX IF NOT EXISTS idx_step_attempts_step ON trigrid.step_attempts (step_id, attempt_no);

CREATE TABLE IF NOT EXISTS trigrid.idempotency_records (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    scope VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    execution_id UUID REFERENCES trigrid.executions(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_idempotency_scope_key UNIQUE (scope, idempotency_key)
);
CREATE INDEX IF NOT EXISTS idx_idempotency_expires ON trigrid.idempotency_records (expires_at);

CREATE TABLE IF NOT EXISTS trigrid.execution_tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    execution_id UUID NOT NULL REFERENCES trigrid.executions(id) ON DELETE CASCADE,
    task_type VARCHAR(20) NOT NULL DEFAULT 'EXECUTE',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    scheduled_for TIMESTAMPTZ NOT NULL DEFAULT now(),
    claimed_by VARCHAR(100),
    lease_expires_at TIMESTAMPTZ,
    attempt_no INTEGER NOT NULL DEFAULT 1,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    claimed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_execution_tasks_type CHECK (task_type IN ('EXECUTE','RETRY')),
    CONSTRAINT ck_execution_tasks_status CHECK (status IN ('PENDING','CLAIMED','DONE','FAILED','CANCELLED'))
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_execution_tasks_pending
  ON trigrid.execution_tasks (execution_id, task_type) WHERE status IN ('PENDING','CLAIMED');
CREATE INDEX IF NOT EXISTS idx_execution_tasks_due
  ON trigrid.execution_tasks (scheduled_for) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_execution_tasks_lease
  ON trigrid.execution_tasks (status, lease_expires_at);
CREATE INDEX IF NOT EXISTS idx_execution_tasks_exec ON trigrid.execution_tasks (execution_id, created_at);
