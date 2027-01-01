-- Phase 11 manual Supabase migration (run in SQL Editor BEFORE starting Phase 11 backend)
-- Identical schema to backend Flyway V13__phase11_audit_logging.sql.
-- Backend connects as the owning service role and bypasses RLS; the policies below
-- only govern anon/authenticated PostgREST access.
-- Idempotent: safe to re-run (IF NOT EXISTS everywhere; the RLS policy is
-- dropped and recreated inside the guarded block).
-- Phase 11: append-only organization audit log / activity feed.
-- Additive and backward compatible: one new table, no changes to existing tables.
-- Audit rows are immutable at the application level (no mutating endpoints);
-- organization_id uses ON DELETE SET NULL so history survives org deletion.
-- Rollback: see docs/sql/phase11_audit_logging.sql (rollback section).

CREATE TABLE IF NOT EXISTS trigrid.audit_logs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     UUID REFERENCES trigrid.organizations (id) ON DELETE SET NULL,
    actor_id            UUID REFERENCES trigrid.users (id) ON DELETE SET NULL,
    actor_email         VARCHAR(255),
    actor_display_name  VARCHAR(255),
    action_type         VARCHAR(60) NOT NULL
                        CHECK (action_type IN (
                            'ORGANIZATION_CREATED', 'ORGANIZATION_UPDATED', 'ORGANIZATION_DELETED',
                            'MEMBER_INVITED', 'MEMBER_JOINED', 'MEMBER_ROLE_CHANGED',
                            'MEMBER_REMOVED', 'MEMBER_LEFT',
                            'INVITATION_CANCELLED', 'INVITATION_REJECTED',
                            'WORKFLOW_CREATED', 'WORKFLOW_UPDATED', 'WORKFLOW_DELETED',
                            'WORKFLOW_ACTIVATED', 'WORKFLOW_DEACTIVATED',
                            'WORKFLOW_WEBHOOK_SECRET_ROTATED',
                            'INTEGRATION_CREATED', 'INTEGRATION_CONFIGURATION_UPDATED',
                            'INTEGRATION_ACTIVATED', 'INTEGRATION_DEACTIVATED', 'INTEGRATION_DELETED',
                            'CONNECTED_ACCOUNT_CONNECTED', 'CONNECTED_ACCOUNT_DISCONNECTED',
                            'EXECUTION_CANCEL_REQUESTED', 'EXECUTION_RETRY_REQUESTED',
                            'ACCESS_DENIED', 'AUTHORIZATION_FAILURE')),
    resource_type       VARCHAR(60) NOT NULL
                        CHECK (resource_type IN (
                            'ORGANIZATION', 'ORGANIZATION_MEMBER', 'ORGANIZATION_INVITATION',
                            'WORKFLOW', 'INTEGRATION', 'CONNECTED_ACCOUNT', 'EXECUTION')),
    resource_id         UUID,
    resource_name       VARCHAR(255),
    description         VARCHAR(500) NOT NULL,
    metadata            JSONB,
    request_id          VARCHAR(64),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_org_created
    ON trigrid.audit_logs (organization_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_logs_org_actor_created
    ON trigrid.audit_logs (organization_id, actor_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_logs_org_action_created
    ON trigrid.audit_logs (organization_id, action_type, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_logs_org_resource
    ON trigrid.audit_logs (organization_id, resource_type, resource_id, created_at DESC);

-- Row Level Security (Supabase): backend connects as the table-owning service role,
-- which bypasses RLS unless FORCE is set; policies below govern anon/authenticated
-- PostgREST access. Read access mirrors VIEW_AUDIT_LOG (OWNER/ADMIN members).
ALTER TABLE trigrid.audit_logs ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'auth') THEN
        EXECUTE $p$ DROP POLICY IF EXISTS audit_logs_admin_read ON trigrid.audit_logs $p$;
        EXECUTE $p$
            CREATE POLICY audit_logs_admin_read ON trigrid.audit_logs
            FOR SELECT TO authenticated
            USING (EXISTS (SELECT 1 FROM trigrid.organization_members m
                           WHERE m.organization_id = audit_logs.organization_id
                             AND m.user_id = auth.uid()::uuid
                             AND m.role IN ('OWNER', 'ADMIN')))
        $p$;
    END IF;
END $$;

-- ---------------------------------------------------------------------------
-- Verification queries (read-only; run after executing the script above)
-- ---------------------------------------------------------------------------
-- SELECT count(*) FROM trigrid.audit_logs;
-- SELECT action_type, count(*) FROM trigrid.audit_logs GROUP BY action_type ORDER BY 2 DESC;
-- SELECT indexname FROM pg_indexes WHERE schemaname = 'trigrid' AND tablename = 'audit_logs';

-- ---------------------------------------------------------------------------
-- Rollback (destructive; drops the Phase 11 table entirely)
-- ---------------------------------------------------------------------------
-- DROP TABLE IF EXISTS trigrid.audit_logs;
