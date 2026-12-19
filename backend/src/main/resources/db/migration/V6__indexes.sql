CREATE INDEX idx_workflows_owner_status
    ON trigrid.workflows (owner_id, status)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_workflow_triggers_schedule_due
    ON trigrid.workflow_triggers (next_fire_at)
    WHERE enabled AND type = 'SCHEDULE';

CREATE INDEX idx_workflow_triggers_app_event
    ON trigrid.workflow_triggers (event_name)
    WHERE enabled AND type = 'APP_EVENT';

CREATE INDEX idx_executions_workflow_created
    ON trigrid.executions (workflow_id, created_at DESC);

CREATE INDEX idx_executions_workflow_status_created
    ON trigrid.executions (workflow_id, status, created_at DESC);

CREATE INDEX idx_executions_recovery_sweeper
    ON trigrid.executions (status, lease_expires_at)
    WHERE status IN ('PENDING', 'RUNNING', 'RETRYING');

CREATE INDEX idx_execution_steps_resume_at
    ON trigrid.execution_steps (resume_at)
    WHERE status IN ('WAITING', 'RETRYING');

CREATE INDEX idx_execution_logs_exec_id
    ON trigrid.execution_logs (execution_id, id);

CREATE INDEX idx_execution_logs_exec_level
    ON trigrid.execution_logs (execution_id, level);

CREATE INDEX idx_integrations_owner
    ON trigrid.integrations (owner_id);

CREATE INDEX idx_notifications_user_read_created
    ON trigrid.notifications (user_id, read, created_at DESC);

CREATE UNIQUE INDEX uq_notifications_exec_node
    ON trigrid.notifications (execution_id, node_id)
    WHERE execution_id IS NOT NULL;

CREATE INDEX idx_records_owner_collection_updated
    ON trigrid.records (owner_id, collection, updated_at DESC);

CREATE INDEX idx_password_reset_tokens_user
    ON trigrid.password_reset_tokens (user_id);

