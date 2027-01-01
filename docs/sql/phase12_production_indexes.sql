-- Phase 12: manual Supabase SQL-Editor twin of Flyway V14__phase12_production_indexes.sql.
-- Canonical path is Flyway on backend boot; run this manually ONLY if your deployment
-- pre-applies migrations (see docs/DEPLOYMENT_GUIDE.md). Statements are idempotent.
-- Rollback: DROP INDEX IF EXISTS trigrid.<name> for:
--   idx_workflows_org_updated, idx_workflows_org_status_updated,
--   idx_executions_org_created, idx_executions_org_status_created,
--   idx_integrations_owner_created, idx_integrations_org_created,
--   idx_connected_accounts_owner_created, idx_connected_accounts_org_created

CREATE INDEX IF NOT EXISTS idx_workflows_org_updated
    ON trigrid.workflows (organization_id, updated_at DESC) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_workflows_org_status_updated
    ON trigrid.workflows (organization_id, status, updated_at DESC) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_executions_org_created
    ON trigrid.executions (organization_id, created_at DESC) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_executions_org_status_created
    ON trigrid.executions (organization_id, status, created_at DESC) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_integrations_owner_created
    ON trigrid.integrations (owner_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_integrations_org_created
    ON trigrid.integrations (organization_id, created_at DESC) WHERE organization_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_connected_accounts_owner_created
    ON trigrid.connected_accounts (owner_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_connected_accounts_org_created
    ON trigrid.connected_accounts (organization_id, created_at DESC) WHERE organization_id IS NOT NULL;
