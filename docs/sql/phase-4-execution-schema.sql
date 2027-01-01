-- ============================================================================
-- SUPERSEDED (Phase 12, 2026-12-31): this Phase 4 aggregate predates V8–V14
-- (still defines the constraint dropped by V9; misses attempts/tasks,
-- parent/trigger/org columns). Do NOT run it against a current database —
-- Hibernate `ddl-auto=validate` will fail at boot. The canonical schema is
-- the Flyway chain in backend/src/main/resources/db/migration/ (V0_1..V14).
-- Kept for history only.
-- ============================================================================
-- Trigrid — Phase 4 Runtime Schema (manual Supabase SQL Editor script)
-- ============================================================================
-- Schema matches docs/04_DATABASE_DESIGN.md and the applied Flyway migrations:
--   * backend/src/main/resources/db/migration/V3__executions_and_records.sql
--   * backend/src/main/resources/db/migration/V4__integrations.sql
--   * backend/src/main/resources/db/migration/V7__phase4_runtime_indexes.sql
--   * supporting notifications/indexes from V5/V6 where relevant
--
-- Safe to run more than once: every statement is guarded. This script NEVER
-- writes to trigrid.flyway_schema_history and is intended ONLY for databases
-- that do not run Flyway directly (for example hosted Supabase SQL Editor).
-- Requires trigrid.users (Phase 1 / V1) to already exist.
--
-- NOTE: On databases managed by Flyway, rely on the Flyway migrations above
-- instead of running this script.

BEGIN;

CREATE SCHEMA IF NOT EXISTS trigrid;

CREATE TABLE IF NOT EXISTS trigrid.executions (
    id                    UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id           UUID         NOT NULL REFERENCES trigrid.workflows (id),
    workflow_version_id   UUID         NOT NULL REFERENCES trigrid.workflow_versions (id),
    trigger_type          VARCHAR(30)  NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    idempotency_key       VARCHAR(255),
    trigger_payload       JSONB,
    retry_of_execution_id UUID         REFERENCES trigrid.executions (id) ON DELETE SET NULL,
    failed_node_id        VARCHAR(64),
    error_code            VARCHAR(60),
    error_message         TEXT,
    locked_by             VARCHAR(100),
    lease_expires_at      TIMESTAMPTZ,
    started_at            TIMESTAMPTZ,
    finished_at           TIMESTAMPTZ,
    duration_ms           BIGINT,
    row_version           BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_executions_status CHECK (
        status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'RETRYING', 'CANCELLED')
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_executions_workflow_idem
    ON trigrid.executions (workflow_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE IF NOT EXISTS trigrid.execution_steps (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    execution_id UUID         NOT NULL REFERENCES trigrid.executions (id) ON DELETE CASCADE,
    node_id      VARCHAR(64)  NOT NULL,
    node_type    VARCHAR(40)  NOT NULL,
    node_name    VARCHAR(150),
    sequence_no  INTEGER      NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    attempt      INTEGER      NOT NULL DEFAULT 0,
    max_attempts INTEGER      NOT NULL DEFAULT 1,
    input        JSONB,
    output       JSONB,
    error_code   VARCHAR(60),
    error_message TEXT,
    resume_at    TIMESTAMPTZ,
    started_at   TIMESTAMPTZ,
    finished_at  TIMESTAMPTZ,
    duration_ms  BIGINT,
    CONSTRAINT ck_execution_steps_status CHECK (
        status IN ('PENDING', 'RUNNING', 'WAITING', 'RETRYING', 'SUCCESS', 'FAILED', 'SKIPPED')
    ),
    CONSTRAINT uq_execution_steps_exec_node UNIQUE (execution_id, node_id)
);

CREATE TABLE IF NOT EXISTS trigrid.execution_logs (
    id           BIGSERIAL   PRIMARY KEY,
    execution_id UUID        NOT NULL REFERENCES trigrid.executions (id) ON DELETE CASCADE,
    step_id      UUID        REFERENCES trigrid.execution_steps (id) ON DELETE CASCADE,
    level        VARCHAR(10) NOT NULL,
    message      TEXT        NOT NULL,
    metadata     JSONB,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_execution_logs_level CHECK (level IN ('DEBUG', 'INFO', 'WARN', 'ERROR'))
);

CREATE TABLE IF NOT EXISTS trigrid.records (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id   UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    collection VARCHAR(80)  NOT NULL,
    record_key VARCHAR(255) NOT NULL,
    data       JSONB        NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_records_collection CHECK (collection ~ '^[a-z0-9_-]{1,80}$'),
    CONSTRAINT uq_records_owner_collection_key UNIQUE (owner_id, collection, record_key)
);

CREATE TABLE IF NOT EXISTS trigrid.credentials (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id         UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    name             VARCHAR(120) NOT NULL,
    type             VARCHAR(30)  NOT NULL,
    secret_encrypted TEXT         NOT NULL,
    key_version      SMALLINT     NOT NULL DEFAULT 1,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_credentials_type CHECK (
        type IN ('SMTP_PASSWORD', 'API_KEY', 'BEARER_TOKEN', 'BASIC_AUTH')
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_credentials_owner_name_lower
    ON trigrid.credentials (owner_id, lower(name));

CREATE TABLE IF NOT EXISTS trigrid.integrations (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id       UUID         NOT NULL REFERENCES trigrid.users (id) ON DELETE CASCADE,
    name           VARCHAR(120) NOT NULL,
    type           VARCHAR(30)  NOT NULL,
    config         JSONB        NOT NULL,
    credential_id  UUID         REFERENCES trigrid.credentials (id) ON DELETE RESTRICT,
    status         VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    last_tested_at TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_integrations_type CHECK (type IN ('SMTP', 'HTTP_API')),
    CONSTRAINT ck_integrations_status CHECK (status IN ('ACTIVE', 'ERROR', 'DISABLED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_integrations_owner_name_lower
    ON trigrid.integrations (owner_id, lower(name));

CREATE INDEX IF NOT EXISTS idx_workflow_triggers_workflow_id
    ON trigrid.workflow_triggers (workflow_id);

CREATE INDEX IF NOT EXISTS idx_executions_workflow_created
    ON trigrid.executions (workflow_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_executions_workflow_status_created
    ON trigrid.executions (workflow_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_execution_logs_exec_id
    ON trigrid.execution_logs (execution_id, id);

CREATE INDEX IF NOT EXISTS idx_execution_logs_exec_level
    ON trigrid.execution_logs (execution_id, level);

CREATE INDEX IF NOT EXISTS idx_integrations_owner
    ON trigrid.integrations (owner_id);

CREATE INDEX IF NOT EXISTS idx_records_owner_collection_updated
    ON trigrid.records (owner_id, collection, updated_at DESC);

COMMIT;
