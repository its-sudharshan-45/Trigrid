-- ============================================================================
-- SUPERSEDED (Phase 12, 2026-12-31): this Phase 2 aggregate predates V8–V14
-- (no organization_id, no Phase 5–12 columns/indexes). Do NOT run it against a
-- current database — Hibernate `ddl-auto=validate` will fail at boot. The
-- canonical schema is the Flyway chain in
-- backend/src/main/resources/db/migration/ (V0_1..V14). Kept for history only.
-- ============================================================================
-- Trigrid — Phase 2 Workflow Schema (manual Supabase SQL Editor script)
-- ============================================================================
-- Schema matches docs/04_DATABASE_DESIGN.md and the applied Flyway migrations:
--   * backend/src/main/resources/db/migration/V2__workflows.sql
--   * workflow indexes from backend/src/main/resources/db/migration/V6__indexes.sql
--
-- Safe to run more than once: every statement/constraint is guarded.
--
-- IMPORTANT:
--   * This script NEVER writes to trigrid.flyway_schema_history.
--   * Do not edit applied Flyway migrations; Flyway checksums them.
--   * Requires trigrid.users (Phase 1 / V1) to already exist.
--   * All objects live in schema trigrid. Supabase is used as managed
--     PostgreSQL only: no Supabase Auth, Data API, Storage, Realtime, or SDK.

BEGIN;

CREATE SCHEMA IF NOT EXISTS trigrid;

-- Keep Supabase API roles off the application schema (mirrors V0_1).
DO $$
DECLARE
    r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['anon', 'authenticated'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('REVOKE ALL ON SCHEMA trigrid FROM %I', r);
            EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA trigrid REVOKE ALL ON TABLES FROM %I', r);
        END IF;
    END LOOP;
END $$;

-- 1. workflows
--    active_version_id references workflow_versions, which is created next;
--    the foreign key is added below to handle the circular reference safely.
CREATE TABLE IF NOT EXISTS trigrid.workflows (
    id                UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id          UUID         NOT NULL REFERENCES trigrid.users (id),
    name              VARCHAR(150) NOT NULL,
    description       TEXT,
    status            VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    latest_version    INTEGER      NOT NULL DEFAULT 1,
    active_version_id UUID,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ,
    CONSTRAINT ck_workflows_status
        CHECK (status IN ('DRAFT', 'ACTIVE', 'INACTIVE'))
);

-- 2. workflow_versions (immutable: the application never UPDATEs these rows)
CREATE TABLE IF NOT EXISTS trigrid.workflow_versions (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id    UUID         NOT NULL REFERENCES trigrid.workflows (id) ON DELETE CASCADE,
    version_number INTEGER      NOT NULL,
    definition     JSONB        NOT NULL,
    schema_version INTEGER      NOT NULL DEFAULT 1,
    change_note    VARCHAR(255),
    created_by     UUID         NOT NULL REFERENCES trigrid.users (id),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflow_versions_wf_num UNIQUE (workflow_id, version_number)
);

-- 3. Circular foreign key: workflows.active_version_id -> workflow_versions.id
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_workflows_active_version'
          AND conrelid = 'trigrid.workflows'::regclass
    ) THEN
        ALTER TABLE trigrid.workflows
            ADD CONSTRAINT fk_workflows_active_version
            FOREIGN KEY (active_version_id)
            REFERENCES trigrid.workflow_versions (id);
    END IF;
END $$;

-- 4. workflow_triggers
CREATE TABLE IF NOT EXISTS trigrid.workflow_triggers (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id        UUID         NOT NULL REFERENCES trigrid.workflows (id) ON DELETE CASCADE,
    node_id            VARCHAR(64)  NOT NULL,
    type               VARCHAR(30)  NOT NULL,
    config             JSONB        NOT NULL DEFAULT '{}',
    webhook_token_hash CHAR(64),
    webhook_secret_enc TEXT,
    cron_expression    VARCHAR(100),
    timezone           VARCHAR(50)  DEFAULT 'UTC',
    event_name         VARCHAR(80),
    next_fire_at       TIMESTAMPTZ,
    last_fired_at      TIMESTAMPTZ,
    enabled            BOOLEAN      NOT NULL DEFAULT false,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_workflow_triggers_type
        CHECK (type IN ('WEBHOOK', 'MANUAL', 'SCHEDULE', 'APP_EVENT')),
    CONSTRAINT ck_workflow_triggers_webhook_token
        CHECK (type <> 'WEBHOOK' OR webhook_token_hash IS NOT NULL),
    CONSTRAINT uq_workflow_triggers_webhook_hash UNIQUE (webhook_token_hash)
);

-- 5. Indexes from 04_DATABASE_DESIGN.md §5 (V2 + workflow indexes in V6)
CREATE UNIQUE INDEX IF NOT EXISTS uq_workflows_owner_name_active
    ON trigrid.workflows (owner_id, lower(name))
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_workflows_owner_status
    ON trigrid.workflows (owner_id, status)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_workflow_triggers_schedule_due
    ON trigrid.workflow_triggers (next_fire_at)
    WHERE enabled AND type = 'SCHEDULE';

CREATE INDEX IF NOT EXISTS idx_workflow_triggers_app_event
    ON trigrid.workflow_triggers (event_name)
    WHERE enabled AND type = 'APP_EVENT';

COMMIT;

-- Verification (read-only): should list all three workflow tables.
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'trigrid'
  AND table_name IN ('workflows', 'workflow_versions', 'workflow_triggers')
ORDER BY table_name;
