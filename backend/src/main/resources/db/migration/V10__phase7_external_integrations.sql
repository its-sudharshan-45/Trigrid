-- Phase 7: External integrations & webhooks (additive, idempotent).
-- Run manually in the Supabase SQL Editor BEFORE starting the Phase 7 backend
-- (Hibernate runs with ddl-auto=validate). Identical to Flyway
-- V10__phase7_external_integrations.sql used locally / in tests.

ALTER TABLE trigrid.executions
    ADD COLUMN IF NOT EXISTS trigger_metadata JSONB;

CREATE TABLE IF NOT EXISTS trigrid.integration_requests (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id            UUID NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    direction           VARCHAR(10) NOT NULL CHECK (direction IN ('INBOUND', 'OUTBOUND')),
    kind                VARCHAR(30) NOT NULL,
    workflow_id         UUID REFERENCES trigrid.workflows (id) ON DELETE SET NULL,
    execution_id        UUID REFERENCES trigrid.executions (id) ON DELETE SET NULL,
    node_id             VARCHAR(64),
    integration_id      UUID REFERENCES trigrid.integrations (id) ON DELETE SET NULL,
    method              VARCHAR(10),
    url                 TEXT,
    status_code         INTEGER,
    success             BOOLEAN NOT NULL DEFAULT false,
    duplicate           BOOLEAN NOT NULL DEFAULT false,
    error_code          VARCHAR(60),
    error_message       TEXT,
    response_body_snippet TEXT,
    duration_ms         BIGINT,
    attempt             INTEGER NOT NULL DEFAULT 1,
    headers             JSONB,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_integration_requests_owner_created
    ON trigrid.integration_requests (owner_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_integration_requests_execution
    ON trigrid.integration_requests (execution_id) WHERE execution_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_integration_requests_workflow_created
    ON trigrid.integration_requests (workflow_id, created_at DESC) WHERE workflow_id IS NOT NULL;
