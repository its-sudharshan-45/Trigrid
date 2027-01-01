-- Phase 12: production query indexes for organization-scoped list paths.
-- Additive and backward compatible: new indexes only (IF NOT EXISTS), no table/data changes.
-- Hot paths filter by organization and sort/filter by recency or status; V12 provided
-- single-column organization indexes, which leave a sort/filter step on every list.
-- Rollback: DROP INDEX IF EXISTS trigrid.<index_name> for each index below
-- (see docs/sql/phase12_production_indexes.sql).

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
