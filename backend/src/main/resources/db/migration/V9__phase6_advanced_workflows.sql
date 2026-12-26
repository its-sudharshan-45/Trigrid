-- Phase 6: Advanced Workflow Capabilities (idempotent; safe via Flyway or manual Supabase SQL Editor run)
-- No destructive statements. Additive only.
--   * executions.parent_execution_id / parent_node_id / depth: sub-workflow parent-child linkage
--   * execution_steps.invocation_key: one step row per loop iteration (was unique per node)
--   * execution_steps.branch_key: parallel branch identity on steps inside a branch
-- NOTE: Hibernate runs with ddl-auto=validate. Apply this migration BEFORE starting a
-- backend build that expects these columns, or startup validation will fail.

ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS parent_execution_id UUID REFERENCES trigrid.executions(id) ON DELETE SET NULL;
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS parent_node_id VARCHAR(64);
ALTER TABLE trigrid.executions ADD COLUMN IF NOT EXISTS depth INTEGER NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_executions_parent
  ON trigrid.executions (parent_execution_id) WHERE parent_execution_id IS NOT NULL;

ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS invocation_key VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE trigrid.execution_steps ADD COLUMN IF NOT EXISTS branch_key VARCHAR(120);

DO $$ BEGIN
  ALTER TABLE trigrid.execution_steps DROP CONSTRAINT uq_execution_steps_exec_node;
EXCEPTION WHEN undefined_object THEN NULL; END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_execution_steps_exec_node_inv
  ON trigrid.execution_steps (execution_id, node_id, invocation_key);

CREATE INDEX IF NOT EXISTS idx_execution_steps_branch
  ON trigrid.execution_steps (execution_id, branch_key) WHERE branch_key IS NOT NULL;
